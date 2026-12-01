#!/usr/bin/env bash
# Ralph loop for one OpenSpec change (see openspec/changes/add-ralph-loop-tooling/design.md).
#
# Usage: script/ralph.sh <change> [max-iterations=10]
#
# Each pass starts a fresh `claude -p` process that does exactly one task of
# openspec/changes/<change>/tasks.md via the `ralph-iteration` skill. All state lives on
# disk (tasks.md, ralph-progress.md, git), so no pass inherits a filled-up context (D2).
# The passes run in a separate git worktree on branch ralph/<change>, so the host's own
# working tree and its running `ng serve` on port 4200 are never touched (D6).
#
# Exit codes (D4):
#   0  COMPLETE  - no open task left
#   1  the iteration cap was reached without a promise
#   2  BLOCKED   - a pass gave up, or a preflight check failed (before any tokens are spent)
#   3  DECIDE    - a pass hit an open question that a human has to answer
#
# Environment:
#   RALPH_NO_COMMIT=1  passes only tick tasks and write the log; the human commits.
#                      Fallback in case the team does not accept the ARBEITSREGELN §5 exception.

set -euo pipefail

REQUIRED_JAVA=25
REQUIRED_NODE=26
# 8180/4300 are the isolated backend/frontend of the browser check (D8). 4200 and 8080 belong
# to the host's own dev stack and are deliberately not checked or touched here.
RALPH_PORTS=(8180 4300)
DEFAULT_MAX_ITERATIONS=10

# ---------------------------------------------------------------------------------------------
# Promise parsing (sourceable without running the loop, tested by script/test/ralph-promise.sh)
# ---------------------------------------------------------------------------------------------

# Reads one pass's output on stdin and prints "<KIND>\t<reason>", where KIND is COMPLETE,
# BLOCKED, DECIDE or CONTINUE. Only the LAST non-empty line counts: a promise that is merely
# quoted somewhere in the middle (e.g. in a progress note) must not end the loop (D4).
parse_promise() {
  local line last=""
  while IFS= read -r line || [[ -n "$line" ]]; do
    line="${line%$'\r'}"
    # Lines with only whitespace count as empty.
    if [[ -n "${line//[[:space:]]/}" ]]; then
      last="$line"
    fi
  done

  # Surrounding whitespace is tolerated, anything else on the line is not.
  local re='^[[:space:]]*<promise>(COMPLETE|BLOCKED:(.*)|DECIDE:(.*))</promise>[[:space:]]*$'
  if [[ "$last" =~ $re ]]; then
    case "${BASH_REMATCH[1]}" in
      COMPLETE) printf 'COMPLETE\t\n' ;;
      BLOCKED:*) printf 'BLOCKED\t%s\n' "${BASH_REMATCH[2]}" ;;
      DECIDE:*) printf 'DECIDE\t%s\n' "${BASH_REMATCH[3]}" ;;
    esac
  else
    printf 'CONTINUE\t\n'
  fi
}

# Maps a promise kind to the script's exit code, or "continue" if the loop goes on.
promise_exit_code() {
  case "$1" in
    COMPLETE) echo 0 ;;
    BLOCKED) echo 2 ;;
    DECIDE) echo 3 ;;
    *) echo continue ;;
  esac
}

# ---------------------------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------------------------

log() { printf '[ralph] %s\n' "$*"; }
err() { printf '[ralph] %s\n' "$*" >&2; }

# Preflight and setup failures all exit 2: the caller treats them like BLOCKED, and no
# tokens have been spent yet.
die() {
  err "$*"
  exit 2
}

# Prints the major version of the JDK in $1, or 0 if there is no usable java there.
java_major() {
  local v
  v=$("$1/bin/java" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -n 1) || true
  echo "${v:-0}"
}

# Finds a JDK >= 25. The default `java` on this machine is 21, so PATH cannot be trusted:
# use JAVA_HOME if it is new enough, else the newest JDK under ~/.jdks, else SDKMAN's default.
find_java_home() {
  if [[ -n "${JAVA_HOME:-}" && "$(java_major "$JAVA_HOME")" -ge "$REQUIRED_JAVA" ]]; then
    echo "$JAVA_HOME"
    return 0
  fi
  local candidate best="" best_dir=""
  for candidate in "$HOME"/.jdks/*/ "$HOME/.sdkman/candidates/java/current/"; do
    candidate="${candidate%/}"
    [[ -x "$candidate/bin/java" ]] || continue
    if [[ "$(java_major "$candidate")" -ge "$REQUIRED_JAVA" ]]; then
      # sort -V picks the newest patch release (temurin-25.0.5 over temurin-25.0.4.1).
      best=$(printf '%s\n%s\n' "$best" "$(basename "$candidate")" | sed '/^$/d' | sort -V | tail -n 1)
      [[ "$best" == "$(basename "$candidate")" ]] && best_dir="$candidate"
    fi
  done
  [[ -n "$best_dir" ]] && echo "$best_dir"
}

# Finds the bin directory of a Node >= 26. Angular 22 needs it, but the nvm default here is
# older, and sourcing nvm.sh inside a `set -u` script is fragile, so look at nvm's install
# folder directly. A Node already on PATH is fine too if it is new enough.
find_node_bin() {
  local nvm_dir="${NVM_DIR:-$HOME/.nvm}" dir
  dir=$(find "$nvm_dir/versions/node" -mindepth 1 -maxdepth 1 -name "v${REQUIRED_NODE}.*" 2>/dev/null | sort -V | tail -n 1)
  if [[ -n "$dir" && -x "$dir/bin/node" ]]; then
    echo "$dir/bin"
    return 0
  fi
  if command -v node >/dev/null 2>&1; then
    local major
    major=$(node -p 'process.versions.node.split(".")[0]' 2>/dev/null || echo 0)
    if [[ "$major" -ge "$REQUIRED_NODE" ]]; then
      dirname "$(command -v node)"
    fi
  fi
}

# True if something listens on the port. ss sees IPv4 and IPv6 listeners (ng serve often binds
# ::1 only); the /dev/tcp probe is the fallback on systems without ss.
port_in_use() {
  local port="$1"
  if command -v ss >/dev/null 2>&1; then
    [[ -n "$(ss -Hltn "sport = :$port" 2>/dev/null)" ]]
  else
    (exec 3<>"/dev/tcp/127.0.0.1/$port") 2>/dev/null
  fi
}

# Writes a `playwright-cli` wrapper into $1 so passes can call the command by name (the skill
# and the D10 allowlist use that name). A global install wins; otherwise npx fetches it.
write_playwright_wrapper() {
  local bin_dir="$1" global=""
  global=$(command -v playwright-cli 2>/dev/null || true)
  mkdir -p "$bin_dir"
  if [[ -n "$global" ]]; then
    printf '#!/usr/bin/env bash\nexec %q "$@"\n' "$global" >"$bin_dir/playwright-cli"
  else
    printf '#!/usr/bin/env bash\nexec npx -y @playwright/cli@latest "$@"\n' >"$bin_dir/playwright-cli"
  fi
  chmod +x "$bin_dir/playwright-cli"
}

# Counts unticked tasks ("- [ ]") in a tasks.md.
count_open_tasks() {
  grep -cE '^[[:space:]]*- \[ \]' "$1" || true
}

# ---------------------------------------------------------------------------------------------
# Main
# ---------------------------------------------------------------------------------------------

main() {
  if [[ $# -lt 1 || $# -gt 2 || "$1" == "-h" || "$1" == "--help" ]]; then
    err "Usage: script/ralph.sh <change> [max-iterations=$DEFAULT_MAX_ITERATIONS]"
    exit 2
  fi
  local change="$1"
  local max="${2:-$DEFAULT_MAX_ITERATIONS}"
  [[ "$max" =~ ^[1-9][0-9]*$ ]] || die "max-iterations must be a positive number, got '$max'"
  # The change name ends up in a branch name and a path, so keep it to OpenSpec's kebab-case.
  [[ "$change" =~ ^[a-z0-9][a-z0-9-]*$ ]] || die "Change not found: '$change' is not a valid change name"

  local root
  root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
  cd "$root"

  # --- Preflight (D11) --------------------------------------------------------------------
  # The change check comes first and stops at once: every later step depends on it.
  command -v openspec >/dev/null 2>&1 || die "openspec is not on PATH (npm i -g @fission-ai/openspec)"
  if ! openspec status --change "$change" --json >/dev/null 2>&1 \
    || [[ ! -f "openspec/changes/$change/tasks.md" ]]; then
    die "Change not found: openspec/changes/$change (or it has no tasks.md yet)"
  fi
  local open_tasks
  open_tasks=$(count_open_tasks "openspec/changes/$change/tasks.md")
  [[ "$open_tasks" -gt 0 ]] || die "Change '$change' has no open tasks in tasks.md, nothing to do"

  # The remaining checks are collected, so one run shows everything that needs fixing.
  local -a problems=()

  local java_home node_bin
  java_home=$(find_java_home || true)
  [[ -n "$java_home" ]] || problems+=("Java $REQUIRED_JAVA not found (JAVA_HOME='${JAVA_HOME:-unset}', ~/.jdks, SDKMAN)")
  node_bin=$(find_node_bin || true)
  [[ -n "$node_bin" ]] || problems+=("Node $REQUIRED_NODE not found, run: nvm install $REQUIRED_NODE")

  command -v claude >/dev/null 2>&1 || problems+=("claude is not on PATH")

  # Postgres from musicvoting/docker-compose.yaml; tests need the separate test DB (D9).
  if ! command -v pg_isready >/dev/null 2>&1 || ! command -v psql >/dev/null 2>&1; then
    problems+=("psql/pg_isready not installed (needed to check PostgreSQL)")
  elif ! pg_isready -q -h localhost -p 5432; then
    problems+=("PostgreSQL does not answer on localhost:5432, run: cd musicvoting && docker compose up -d")
  elif ! PGPASSWORD=musicvoting psql -h localhost -p 5432 -U musicvoting -d musicvoting_test \
    -tAc 'select 1' >/dev/null 2>&1; then
    problems+=("Test database musicvoting_test is missing, run: script/create-test-db.sh")
  fi

  local port
  for port in "${RALPH_PORTS[@]}"; do
    if port_in_use "$port"; then
      problems+=("Port $port is in use (needed for the isolated browser-check stack)")
    fi
  done

  # Environment for every pass (D7): the skill must not have to know about nvm or ~/.jdks.
  local tool_dir
  tool_dir=$(mktemp -d "${TMPDIR:-/tmp}/ralph-bin.XXXXXX")
  # shellcheck disable=SC2064  # expand now: tool_dir is local and gone when the trap fires
  trap "rm -rf '$tool_dir'" EXIT
  write_playwright_wrapper "$tool_dir"
  if [[ -n "$java_home" ]]; then
    export JAVA_HOME="$java_home"
    PATH="$JAVA_HOME/bin:$PATH"
  fi
  [[ -n "$node_bin" ]] && PATH="$node_bin:$PATH"
  export PATH="$tool_dir:$PATH"
  # Karma needs CHROME_BIN. The documented default is chromium-browser, but not every machine
  # has it (some only have Google Chrome), so an existing CHROME_BIN wins and other browsers
  # are tried before giving up.
  if [[ -z "${CHROME_BIN:-}" || ! -x "${CHROME_BIN:-}" ]]; then
    CHROME_BIN=""
    local browser
    for browser in /usr/bin/chromium-browser /usr/bin/chromium /usr/bin/google-chrome; do
      if [[ -x "$browser" ]]; then CHROME_BIN="$browser"; break; fi
    done
  fi
  export CHROME_BIN
  [[ -n "$CHROME_BIN" ]] || problems+=("No Chromium/Chrome found for CHROME_BIN (tried chromium-browser, chromium, google-chrome)")

  # Only worth trying once Node is there; the first call may download the package.
  if [[ -n "$node_bin" ]] && ! timeout 180 playwright-cli --version >/dev/null 2>&1; then
    problems+=("playwright-cli does not run (tried: playwright-cli --version via $(sed -n 2p "$tool_dir/playwright-cli"))")
  fi

  if [[ ${#problems[@]} -gt 0 ]]; then
    err "Preflight failed:"
    local p
    for p in "${problems[@]}"; do err "  - $p"; done
    exit 2
  fi

  # --- Worktree + branch (D6) ------------------------------------------------------------
  local branch="ralph/$change"
  local worktree
  worktree="$(dirname "$root")/$(basename "$root")-ralph-$change"
  if [[ -d "$worktree" ]]; then
    local current
    current=$(git -C "$worktree" rev-parse --abbrev-ref HEAD 2>/dev/null || true)
    [[ "$current" == "$branch" ]] || die "$worktree exists but is not on $branch (found '${current:-no git worktree}')"
    log "Reusing worktree $worktree ($branch)"
  elif git show-ref --verify --quiet "refs/heads/$branch"; then
    git worktree add "$worktree" "$branch" >/dev/null || die "git worktree add failed for existing $branch"
    log "Re-attached existing branch $branch at $worktree"
  else
    local base
    base=$(git rev-parse --abbrev-ref HEAD)
    git worktree add "$worktree" -b "$branch" >/dev/null || die "git worktree add failed"
    log "Created $branch from $base at $worktree"
    # Uncommitted work in the main tree does not travel into the new worktree.
    [[ -z "$(git status --porcelain)" ]] || log "Note: the main working tree has uncommitted changes; they are NOT in $branch"
  fi

  # The change may exist only uncommitted in the main tree; the passes would not see it.
  [[ -f "$worktree/openspec/changes/$change/tasks.md" ]] \
    || die "Change not found in $worktree: commit openspec/changes/$change on the base branch first"

  # A dirty worktree is intentional after BLOCKED/DECIDE (the skill leaves the half-done work
  # uncommitted for the human) and after a RALPH_NO_COMMIT run. In commit mode a new pass would
  # sweep that unreviewed work into its own task commit, so stop and say what to do. With
  # RALPH_NO_COMMIT=1 the human commits anyway, so resuming on a dirty tree is allowed.
  if [[ -n "$(git -C "$worktree" status --porcelain)" ]]; then
    if [[ "${RALPH_NO_COMMIT:-0}" == "1" ]]; then
      log "Worktree has uncommitted changes; continuing because RALPH_NO_COMMIT=1"
    else
      err "Worktree $worktree has uncommitted changes (left by a BLOCKED/DECIDE pass or a RALPH_NO_COMMIT run)."
      err "Review them first (git -C $worktree status / diff, see ralph-progress.md), then either"
      err "  - commit them yourself (e.g. after fixing the blocker or answering the question),"
      err "  - set them aside: git -C $worktree stash -u   (or discard them), or"
      err "  - resume without commits: RALPH_NO_COMMIT=1 script/ralph.sh $change"
      exit 2
    fi
  fi

  # node_modules is per worktree; install it once so the frontend gate does not start with it.
  if [[ ! -d "$worktree/musicvoting/frontend/node_modules" ]]; then
    log "Running npm ci in $worktree/musicvoting/frontend (once)"
    (cd "$worktree/musicvoting/frontend" && npm ci --no-audit --no-fund) || die "npm ci failed in the worktree frontend"
  fi

  # --- Loop (D2, D4) ---------------------------------------------------------------------
  local progress="$worktree/openspec/changes/$change/ralph-progress.md"
  local log_dir="$worktree/ai/scratch/ralph/$change"
  mkdir -p "$log_dir"

  local prompt="Use the ralph-iteration skill to do exactly one loop pass on the OpenSpec change '$change'."
  if [[ "${RALPH_NO_COMMIT:-0}" == "1" ]]; then
    export RALPH_NO_COMMIT=1
    prompt+=" RALPH_NO_COMMIT=1: do not run git commit; only tick the task and append the progress log."
  fi

  log "Change $change: $open_tasks open task(s), up to $max pass(es), Java $(java_major "$JAVA_HOME"), Node $(node -v)"

  local i out_file result kind reason code
  for ((i = 1; i <= max; i++)); do
    out_file="$log_dir/pass-$(date +%Y%m%d-%H%M%S)-$i.log"
    log "Pass $i/$max (output: $out_file)"
    # stdin from /dev/null: claude -p must never wait for input in an unattended loop.
    # tee shows the output live and keeps it for the promise check and later review.
    if ! (cd "$worktree" && claude -p "$prompt" --permission-mode acceptEdits </dev/null 2>&1) | tee "$out_file"; then
      reason="claude -p exited with an error in pass $i (see $out_file)"
      kind=BLOCKED
    else
      result=$(parse_promise <"$out_file")
      kind="${result%%$'\t'*}"
      reason="${result#*$'\t'}"
    fi

    code=$(promise_exit_code "$kind")
    if [[ "$code" == "continue" ]]; then
      continue
    fi
    if [[ "$kind" != "COMPLETE" ]]; then
      record_stop "$progress" "$kind" "$reason" "$i"
    fi
    log "$kind${reason:+: $reason}"
    exit "$code"
  done

  log "Iteration cap ($max) reached; $(count_open_tasks "$worktree/openspec/changes/$change/tasks.md") task(s) still open"
  exit 1
}

# D4: the reason of BLOCKED/DECIDE must end up in ralph-progress.md. The pass usually writes
# it itself; this covers passes that crashed or forgot. It is NOT committed: the skill leaves
# the half-done work of a BLOCKED/DECIDE pass uncommitted for the human, and the log entry
# belongs to that same review.
record_stop() {
  local progress="$1" kind="$2" reason="$3" pass="$4"
  if [[ -f "$progress" ]] && grep -qF -- "$reason" "$progress"; then
    return 0
  fi
  if [[ ! -f "$progress" ]]; then
    printf '# Ralph progress\n\n## Codebase Patterns\n\n## Log\n' >"$progress"
  fi
  printf '\n### %s — %s (written by ralph.sh, pass %s)\n\n- Status: %s\n- Reason: %s\n' \
    "$(date '+%Y-%m-%d %H:%M')" "$kind" "$pass" "${kind,,}" "$reason" >>"$progress"
}

# Run only when executed, not when sourced (script/test/ralph-promise.sh sources the parser).
if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
  main "$@"
fi
