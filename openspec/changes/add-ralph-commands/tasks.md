# Tasks

Backend tests: `cd musicvoting/backend && ./mvnw test` (needs `cd musicvoting && docker compose up -d` and the `musicvoting_test` DB). Frontend tests: `cd musicvoting/frontend && npx ng test --watch=false --browsers=ChromeHeadless` (set `CHROME_BIN` if Karma cannot find Chrome). No app code changes in this change.

## 1. Commands (design D1–D4)

- [x] 1.1 Write `.claude/commands/ralph/run.md` per D2 (frontmatter, input handling, readiness check, background start, result report, guardrails: no push/merge/worktree removal). Verify: `/ralph:run` shows up as a command; it references only `script/ralph.sh`, `openspec`, `git` read commands
- [x] 1.2 Write `.claude/commands/ralph/status.md` per D3. Verify: `/ralph:status does-not-exist` reports that no worktree/branch exists; `/ralph:status` without argument lists `ralph/*` worktrees (or none)

## 2. Docs

- [x] 2.1 Mention `/ralph:run` and `/ralph:status` in the Ralph sections of `CLAUDE.md` and `README.adoc`. Verify: both sections name the commands
- [x] 2.2 All backend and frontend tests pass (no app code changed; confirm nothing broke) — no app code changed since the green run on 2026-12-01 (backend 231, frontend 434)
