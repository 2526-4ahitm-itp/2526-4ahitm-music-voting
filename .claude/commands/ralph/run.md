---
name: "Ralph: Run"
description: Start the Ralph loop (script/ralph.sh) for one OpenSpec change in its own worktree and report the result
category: Workflow
tags: [workflow, ralph, openspec]
---

Start the Ralph loop for one OpenSpec change. The loop itself lives in `script/ralph.sh`; this command only checks, starts and reports. It never re-implements the loop.

**Input**: `/ralph:run <change> [max]` — `max` = maximum passes (default 10).

**Steps**

1. **Resolve the change.** Use the argument. If it is missing, run `openspec list --json`, show the active changes with open tasks and ask which one (AskUserQuestion). Do not guess.

2. **Readiness check** (stop and tell the user on the first failure):
   - `openspec/changes/<change>/tasks.md` exists and has at least one open `- [ ]` task.
   - The change folder is committed on the current branch: `git status --porcelain -- openspec/changes/<change>` is empty. The loop's worktree starts from the current branch, so uncommitted artifacts would be invisible to it. If it is dirty, say so and offer to commit the artifacts — commit only after the user agrees (ARBEITSREGELN §5).
   - Read the `tasks.md` briefly. If tasks lack concrete `Verify:` lines or look too big for one pass, point it out and ask whether to start anyway.
   - Note the current branch (`git branch --show-current`) for the report.

3. **Start the loop** with the Bash tool as a background command (`run_in_background: true`), from the repo root:
   ```bash
   script/ralph.sh <change> [max]
   ```
   Tell the user in one line: worktree `../<repo>-ralph-<change>`, branch `ralph/<change>`, their own checkout and port 4200 stay untouched, `/ralph:status <change>` shows progress. Do not poll; wait for the completion notification.

4. **Report when it ends.** Map the exit code:

   | Exit | Meaning | Next step for the user |
   |---|---|---|
   | 0 | COMPLETE — all tasks done | review the branch, then archive/merge after asking |
   | 1 | iteration cap reached | `/ralph:run <change> <max>` again to continue |
   | 2 | BLOCKED or preflight failed | fix the reason, then run again |
   | 3 | DECIDE — a question for the team | answer it in specs/design (interactively), then run again |

   Then show, read-only:
   - the last lines of the background output (the `[ralph]` lines),
   - `git log --oneline <current-branch>..ralph/<change>`,
   - on 2/3: the reason from the last block of `<worktree>/openspec/changes/<change>/ralph-progress.md`.

**Guardrails**
- Never push, merge, rebase or delete the `ralph/<change>` branch or its worktree.
- Never edit files inside the worktree while the loop runs.
- Do not start a second loop for the same change while one is running (`pgrep -af "[r]alph.sh <change>"`).
- Proposal, specs and design stay interactive; on DECIDE help the user answer the question, do not let the loop guess.
