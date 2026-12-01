# Design

## Context

- `script/ralph.sh <change> [max=10]` (archived change `add-ralph-loop-tooling`) runs preflight, creates/reuses the worktree `../<repo>-ralph-<change>` on `ralph/<change>` **from the current branch**, and loops `claude -p`. Exit codes: 0 COMPLETE, 1 cap, 2 BLOCKED/preflight, 3 DECIDE. Per-pass output goes to `<worktree>/ai/scratch/ralph/<change>/pass-*.log`; memory is `<worktree>/openspec/changes/<change>/ralph-progress.md`.
- Slash commands live in `.claude/commands/<group>/<name>.md` with frontmatter (`name`, `description`, `category`, `tags`), see `.claude/commands/opsx/apply.md`.
- `.claude/settings.json` holds the shared allowlist that also governs loop passes.

## Goals / Non-Goals

Goals: start and observe the loop from an interactive Claude session; no new logic beyond what `ralph.sh` already does.
Non-Goals: `/ralph:ready`; pushing or merging; running the loop without `ralph.sh`.

## Decisions

### D1 — Two commands under `.claude/commands/ralph/`
`run.md` → `/ralph:run`, `status.md` → `/ralph:status`, same frontmatter style as `opsx`.
*Rejected:* a skill (skills trigger implicitly; starting a loop must be explicit).

### D2 — `/ralph:run` is a thin wrapper around `ralph.sh`
Steps: resolve the change (argument, else `openspec list --json` and ask); quick readiness check (change exists, `tasks.md` has open `- [ ]` tasks, the change folder is committed on the current branch because the worktree starts from it, otherwise stop and offer to commit after asking); start `script/ralph.sh <change> [max]` as a background command; when it ends, report exit code meaning, `git log --oneline <current-branch>..ralph/<change>`, and on BLOCKED/DECIDE the reason from the last progress-log block. Never push, merge or delete the worktree.
*Rationale:* preflight, worktree and loop logic stay in one place (the script). *Rejected:* re-implementing the loop in the command.

### D3 — `/ralph:status` is read-only
Shows: whether a loop runs (`pgrep -af "[r]alph.sh <change>"`), worktree path and branch, open/done task counts and the next open task from the worktree's `tasks.md`, the last progress-log block, commits on `ralph/<change>` ahead of the current branch. Without an argument it lists all `ralph/*` branches/worktrees (`git worktree list`, `git branch --list 'ralph/*'`).

### D4 — No allowlist change
`script/ralph.sh` is not added to `.claude/settings.json`: the allowlist also applies to loop passes, which must never start a nested loop. The interactive session asks once for permission.

## Risks / Trade-offs

- The background loop can run for a long time; the session must stay open to get the completion report. → `/ralph:status` works from any later session.
- An uncommitted change folder would be invisible in the worktree. → D2 checks it first.

## Migration Plan

None; new files only. The DB schema (`setup.sql`) does not change.

## Open Questions

None.
