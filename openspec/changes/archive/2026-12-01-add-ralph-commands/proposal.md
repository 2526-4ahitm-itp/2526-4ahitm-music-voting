# Proposal: Add Ralph slash commands

Follow-up to the archived change `2026-12-01-add-ralph-loop-tooling`.

## Why

The Ralph loop can only be started from a terminal with `script/ralph.sh <change> [max]`, and its state is spread over a separate worktree, a branch and a progress log. The team works inside Claude Code and wants to start and watch the loop from there with a slash command, like `/opsx:apply`.

## What Changes

- New command `/ralph:run <change> [max]` (`.claude/commands/ralph/run.md`): checks that the change is ready to loop, starts `script/ralph.sh` in the background, and reports the result (exit code, commits on `ralph/<change>`, BLOCKED/DECIDE reason) when it ends. It never pushes or merges.
- New command `/ralph:status [change]` (`.claude/commands/ralph/status.md`): read-only overview of a loop: running or not, open/done tasks in the worktree, last progress-log block, commits on `ralph/<change>`.
- Docs: Ralph sections in `CLAUDE.md` and `README.adoc` name the commands.
- Not in this change: `/ralph:ready` (deep check of tasks.md). It stays planned for after the pilot.

## Capabilities

### New Capabilities
_None._ Developer tooling only; the app's behavior does not change (`skip_specs: true`).

### Modified Capabilities
_None._

## Impact

- Claude tooling: two new command files. `.claude/settings.json` is unchanged; `script/ralph.sh` is deliberately not on the allowlist, so loop passes cannot start a nested loop, and the interactive session asks once.
- Docs: `CLAUDE.md`, `README.adoc`.
- Backend, frontend, iOS, DB schema, Hugo docs and slides are not affected.
