---
name: "Ralph: Status"
description: Show the state of a Ralph loop (running?, tasks, last log block, commits) — read-only
category: Workflow
tags: [workflow, ralph, openspec]
---

Show the state of Ralph loops. **Read-only**: change nothing, start nothing, commit nothing.

**Input**: `/ralph:status [change]`.

**Without a change**: list every Ralph worktree and branch — `git worktree list` (rows on `ralph/*`) and `git branch --list 'ralph/*'` — plus running loops (`pgrep -af "[s]cript/ralph.sh"` — the brackets stop pgrep from matching its own command line). If there are none, say "Keine Ralph-Loops vorhanden." and stop. Otherwise show a short table and suggest `/ralph:status <change>`.

**With a change**:

1. Find the worktree for branch `ralph/<change>` in `git worktree list`. If neither the worktree nor the branch exists, say that no loop has run for this change yet (`/ralph:run <change>` starts one) and stop.
2. Collect:
   - **Running?** `pgrep -af "[r]alph.sh <change>"` → running / not running.
   - **Tasks** from `<worktree>/openspec/changes/<change>/tasks.md`: count `- [x]` and `- [ ]`, and name the next open task.
   - **Last log block** from `<worktree>/openspec/changes/<change>/ralph-progress.md` (the last `### …` block: task, status, gate, commit; on BLOCKED/DECIDE the reason).
   - **Commits**: `git log --oneline <current-branch>..ralph/<change>`.
   - **Uncommitted work** in the worktree: `git -C <worktree> status --short` (expected after BLOCKED/DECIDE or with `RALPH_NO_COMMIT=1`).
   - **Latest pass log**: newest file in `<worktree>/ai/scratch/ralph/<change>/`, its last ~10 lines.
3. Present it compactly:
   ```
   ## Ralph: <change>
   Status:   läuft | gestoppt
   Worktree: <path>  (Branch ralph/<change>)
   Tasks:    3/7 erledigt — nächster: 2.1 …
   Letzter Log-Eintrag: 1.3 — done — feat(backend): 1.3 …
   Commits:  3 vor <current-branch>
   Uncommittet: keine | <files>
   ```
   Then one line with the sensible next step (wait, `/ralph:run` again, answer the DECIDE question, or review/merge after asking).
