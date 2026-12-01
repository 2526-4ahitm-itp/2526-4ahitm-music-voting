# Ralph progress — <change>

Written by the `ralph-iteration` skill, one block per loop pass. Read "Codebase Patterns" first.
Archived together with the change. Do not quote promise lines (`<promise>…</promise>`) in this file.

## Codebase Patterns

<!-- Short, reusable facts for later passes. Rewrite this section when a pattern changes; keep it under ~15 lines.
     Patterns that matter beyond this change also go to the backend/frontend skill or CLAUDE.md. -->

- _None yet._

## Log

<!-- Append-only. One block per pass, newest at the bottom. Copy the example format, then delete the example block on the first pass. -->

### 2026-01-01 12:00 — Task 1.1 (example)

- **Status:** done | blocked | decide
- **Done:** Added `%test` datasource URL so backend tests use `musicvoting_test`.
- **Files:** `musicvoting/backend/src/main/resources/application.properties`, `.../TestDatabaseTest.java`
- **Gate:** backend `./mvnw test` green (42 tests); `openspec validate <change>` valid
- **Browser check:** not a UI task | passed (screenshots in `ai/scratch/ralph/<change>/`) | manual check needed: <flow and why>
- **Commit:** `feat(backend): 1.1 use separate test database` | not committed (RALPH_NO_COMMIT=1)
- **Learnings:** Quarkus derives `quarkus.http.port` from `app.public.port`; override the latter.
