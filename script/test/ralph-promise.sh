#!/usr/bin/env bash
# Checks the promise parser of script/ralph.sh (design D4) without starting claude.
# ralph.sh is sourced: its main guard keeps the loop from running, so only the
# parse_promise / promise_exit_code functions are loaded and fed sample pass outputs.
#
# Usage: script/test/ralph-promise.sh   (exits 0 and prints one PASS per case)

set -euo pipefail

# shellcheck source=../ralph.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/ralph.sh"

failures=0

# check <name> <output> <expected exit code or "continue"> [expected reason]
check() {
  local name="$1" output="$2" want_code="$3" want_reason="${4:-}" result kind reason code
  result=$(printf '%s' "$output" | parse_promise)
  kind="${result%%$'\t'*}"
  reason="${result#*$'\t'}"
  code=$(promise_exit_code "$kind")
  if [[ "$code" == "$want_code" && "$reason" == "$want_reason" ]]; then
    echo "PASS: $name"
  else
    echo "FAIL: $name (got code '$code' reason '$reason', want '$want_code' reason '$want_reason')"
    failures=$((failures + 1))
  fi
}

check "COMPLETE as last line -> 0" \
  $'Task 4.2 done.\nAll tasks ticked.\n<promise>COMPLETE</promise>\n' 0

# Trailing blank lines must not hide the promise: only the last NON-empty line counts.
check "BLOCKED -> 2 with reason" \
  $'Gate failed.\n<promise>BLOCKED:backend tests red in QueueResourceTest</promise>\n\n  \n' \
  2 "backend tests red in QueueResourceTest"

check "DECIDE -> 3" \
  $'Spec and design disagree.\n<promise>DECIDE:should auto-filled songs be votable?</promise>' \
  3 "should auto-filled songs be votable?"

# The case snarktank's whole-output grep gets wrong: a quoted promise must not end the loop.
check "quoted promise in the middle -> continue" \
  $'Logged: the next pass ends with <promise>COMPLETE</promise> when done.\n<promise>COMPLETE</promise> is not printed yet\nTask 2.1 committed, more tasks open.\n' \
  continue

check "empty output -> continue" "" continue

if [[ $failures -gt 0 ]]; then
  echo "$failures case(s) failed"
  exit 1
fi
