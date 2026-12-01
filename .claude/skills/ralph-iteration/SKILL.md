---
name: ralph-iteration
description: One Ralph loop pass on one OpenSpec change — implement exactly the first open task in tasks.md, run the test gate, log, commit, and end with a promise line. Use ONLY when the prompt says it is a Ralph loop pass (started by script/ralph.sh). Do not use in normal interactive sessions; use openspec-apply-change there.
---

# Ralph iteration — one pass, one task

You are one pass of a Ralph loop started by `script/ralph.sh`. You have a fresh context. Your memory is on disk only: `tasks.md`, `ralph-progress.md` and `git log`. You run inside the worktree `../<repo>-ralph-<change>` on branch `ralph/<change>`.

**Input:** the change name from the prompt. `ralph.sh` has already exported `JAVA_HOME` (Java 25), `CHROME_BIN`, the Node 26 `PATH` and the `playwright-cli` wrapper. Do not run `nvm` or set these yourself.

## Hard rules

- **Exactly one task per pass.** Never start a second task, even if the first was quick.
- **Never** `git push`. Never edit `proposal.md`, `design.md` or anything under `specs/` (change or `openspec/specs/`). Never archive.
- **Never** leave the worktree or touch the main working tree. Never use port 4200 or 8080, and never use the dev DB `musicvoting`.
- **Never guess.** A spec gap, an open question (CLAUDE.md "Open questions") or a contradiction between task and spec/design → stop with `DECIDE:<question>`.
- No placeholders, no `TODO` instead of the real implementation, no tests without `expect`/assertions.
- A command that is refused by the permission allowlist → stop with `BLOCKED:command not allowed: <command>`. Do not look for a workaround.
- Follow `ai/ARBEITSREGELN.md` (comments explain why, tests for every change, Conventional Commits).

## Steps

1. **Load the change.**
   ```bash
   openspec status --change "<change>" --json
   openspec instructions apply --change "<change>" --json
   ```
   Read every file under `contextFiles` (proposal, design, delta specs, tasks).

2. **Load memory.** Read `openspec/changes/<change>/ralph-progress.md` — "Codebase Patterns" first, then the last log blocks. If the file does not exist, create it from `.claude/skills/ralph-iteration/ralph-progress.md` (replace `<change>`, drop the example block). Then run `git log --oneline -10`.

3. **Pick the task.** Take the first `- [ ]` in `tasks.md`. Its ID is the number in the file (`2.3`, `3b.1`). If there is none → `<promise>COMPLETE</promise>`. If it clearly does not fit one pass → log it and end with `BLOCKED:task too big: <id>`.

4. **Search before you build.** Do not assume it is not implemented. Grep/read the code for existing classes, endpoints, components and tests that already cover part of the task.

5. **Implement.** Load the `backend` and/or `frontend` skill for the layer you touch. Write code comments that explain *why* (ARBEITSREGELN §4) and tests with real expectations (§3). Keep the change minimal and scoped to the task and its `Verify:` line.

6. **Run the gate** (table below) and, for visible UI changes, the browser check. Also do what the task's `Verify:` line asks. Red gate → fix it in this pass. If you cannot get it green, end with `BLOCKED:<what fails>`.

7. **Record.**
   - Tick the task: `- [ ]` → `- [x]` in `tasks.md`.
   - Append one block to `## Log` in `ralph-progress.md` (format below). Update `## Codebase Patterns` if you learned something reusable.
   - Commit (see "Commit"): code, tests, the tick and the progress block in one commit.

8. **End.** The last non-empty line of your output is exactly one promise (below), or no promise if open tasks remain and this pass succeeded.

## Test gate per touched layer

Run from the worktree root (`cd` into the module first). Run only the rows for layers this task touched; the `openspec` row always runs because every pass edits `tasks.md`.

| Layer touched | Command(s) | Green means |
|---|---|---|
| Backend (`musicvoting/backend/`) | `cd musicvoting/backend && ./mvnw test` | `BUILD SUCCESS`, 0 failures/errors (runs against `musicvoting_test`) |
| Frontend (`musicvoting/frontend/`) | `cd musicvoting/frontend && npx ng test --watch=false --browsers=ChromeHeadless` then `npx ng build` | all specs pass, build without errors |
| OpenSpec (`openspec/`) | `openspec validate <change>` | valid |
| iOS (`musicvoting/app/`) | none automated | end with `BLOCKED:ios task needs manual build` |

## Browser check (UI tasks only)

For tasks that change visible UI, start an isolated stack in the worktree. Start both as background commands and stop both before the pass ends, also when it ends with BLOCKED.

1. Backend on 8180 against the test DB:
   ```bash
   cd musicvoting/backend && ./mvnw quarkus:dev -Dapp.public.port=8180 -Dquarkus.datasource.jdbc.url=jdbc:postgresql://localhost:5432/musicvoting_test
   ```
2. Frontend on 4300, `/api` proxied to 8180:
   ```bash
   cd musicvoting/frontend && npx ng serve --port 4300 --proxy-config proxy.ralph.json
   ```
   Wait until both are ready by reading their background output (backend: `Listening on: http://0.0.0.0:8180`, frontend: `Local: http://localhost:4300`). `curl` and `sleep` are not on the allowlist and are not needed.
3. Drive it with the named session `ralph` (commands: see the `playwright-cli` skill):
   ```bash
   playwright-cli -s=ralph open http://localhost:4300
   playwright-cli -s=ralph snapshot
   playwright-cli -s=ralph click <ref>      # fill, goto, …
   playwright-cli -s=ralph screenshot
   ```
   Check what the task and its spec scenarios describe (texts, German strings verbatim, element present/absent). Save screenshots under `ai/scratch/ralph/<change>/` (git-ignored, never commit them; `script/ralph.sh` creates the folder, so no `mkdir` is needed).
4. Close the session (`playwright-cli -s=ralph close`) and stop both background processes with the background-task stop tool (`kill` is not on the allowlist).

**Fallback:** flows that need Spotify/YouTube OAuth or DRM playback cannot run headless. Do not try to log in. Cover them with DOM-level unit specs and write `manual check needed: <flow, what to look at>` in the log block. This is not a BLOCKED reason.

## Commit

- One commit per task, Conventional Commits with the task ID:
  `feat(frontend): 2.3 show search results in place of the queue`
- `git add` only the files of this task (code, tests, `tasks.md`, `ralph-progress.md`), then `git commit`. Never `git push`.
- **`RALPH_NO_COMMIT=1`** (`ralph.sh` states it in the prompt when set): do not `git add` or `git commit`. Still tick the task and append the log block, and write `not committed (RALPH_NO_COMMIT=1)` in its Commit line. The human commits.

## `ralph-progress.md`

Lives at `openspec/changes/<change>/ralph-progress.md`, is committed with each task and archived with the change. Template: `ralph-progress.md` in this skill folder.

- `## Codebase Patterns` — short, reusable facts for later passes. Rewrite when needed. Patterns that matter beyond this change also go to the `backend`/`frontend` skill or CLAUDE.md, never only into the log.
- `## Log` — append-only, one block per pass:
  `### <YYYY-MM-DD HH:MM> — Task <id>` with Status, Done, Files, Gate (results), Browser check (result or `manual check needed: …`), Commit, Learnings.

On BLOCKED or DECIDE: do not tick the task. Append a block with `Status: blocked|decide` and the full reason/question, then leave the work uncommitted in the worktree for the human.

Never write a literal promise line into the log or anywhere else in your output except the final line.

## Promise (last line)

`script/ralph.sh` only looks at the **last non-empty line** of your output. It must be exactly one of:

| Line | When | ralph.sh exit |
|---|---|---|
| `<promise>COMPLETE</promise>` | no `- [ ]` left in `tasks.md` after this pass | 0 |
| `<promise>BLOCKED:<reason></promise>` | cannot finish the task (gate red, task too big, iOS, command not allowed, missing tool) | 2 |
| `<promise>DECIDE:<question></promise>` | a human must decide (spec gap, open question, contradiction) | 3 |
| _(no promise)_ | task done, open tasks remain → next pass | loop continues |

Keep reason/question on one line. Print nothing after the promise.
