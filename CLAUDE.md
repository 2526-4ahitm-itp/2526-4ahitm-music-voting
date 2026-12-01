# MusicVoting — Claude Instructions

## Project

Party music-voting web app (HTBLA Leonding, 5AHITM ITP). Guests join anonymously via QR code, add and like songs; music plays on a shared monitor/TV. Host authenticates once per party via Spotify or YouTube OAuth.

Team: Miriam Gnadlinger (lead), Simone Sperrer, Marlies Winklbauer.

## Stack

| Layer | Technology |
|---|---|
| Backend | Quarkus (Java 25), REST + SSE |
| Frontend | Angular 22 (web — guest, host, dashboard) |
| Database | PostgreSQL 19 via Docker |
| Mobile (optional) | SwiftUI iOS app |
| Docs | Hugo site under `hugo/` |

Key directories:
- `musicvoting/backend/` — Quarkus backend
- `musicvoting/frontend/` — Angular frontend
- `musicvoting/app/` — SwiftUI iOS app
- `hugo/` — documentation site only
- `openspec/` — specs and change proposals (must stay at repo root for OpenSpec tooling)
- `deployment/` — everything for deploying:
  - `deployment/k8s/` — Kubernetes manifests (LeoCloud, applied by `.github/workflows/build-push-deploy.yml`)
  - `deployment/compose/` — local stack from prebuilt GHCR images + PostgreSQL
  - `deployment/server/` — own server with Caddy + HTTPS (see `PLACEHOLDERS.md`)
- `ai/` — AI-agent documents:
  - `ai/ARBEITSREGELN.md` — team working rules
  - `ai/scratch/` — git-ignored scratch space for prompts and notes
- `script/` — local dev start scripts (DB, backend, frontend)
- `.claude/` (skills, commands) and this `CLAUDE.md` stay at the repo root because Claude Code loads them from there.

## Working rules

Binding team rules (spec-driven, tests, commits, docs, versions) live in `ai/ARBEITSREGELN.md` — follow them:

@ai/ARBEITSREGELN.md

## Spec-driven development (OpenSpec)

All feature work goes through the OpenSpec workflow. The skill is at `.claude/skills/openspec/SKILL.md` — invoke it via `/openspec` or when working in `openspec/`.

Directory layout:
- `openspec/specs/<domain>/spec.md` — current agreed behavior (source of truth)
- `openspec/changes/<name>/` — in-progress change (proposal → delta specs → design → tasks → implement → verify → archive)
- `openspec/changes/archive/` — completed changes (history only)

**Never edit `openspec/specs/` directly for a new feature or fix.** Always go through a change proposal under `openspec/changes/<name>/`.

## Ralph loop (unattended apply)

For a change whose `tasks.md` is complete and concrete, `script/ralph.sh <change> [max=10]` replaces `/opsx:apply`: it runs one fresh `claude -p` per task (skill `ralph-iteration`) in the worktree `../<repo>-ralph-<change>` on branch `ralph/<change>`. Planning (proposal, specs, design, tasks) stays interactive. From a Claude session: `/ralph:run <change> [max]` (checks, starts the script in the background, reports) and `/ralph:status [change]` (read-only progress).

- Exit codes: `0` COMPLETE, `1` iteration cap, `2` BLOCKED (also preflight failure), `3` DECIDE (a question for the team).
- Memory per change: `openspec/changes/<change>/ralph-progress.md` (Codebase Patterns + one log block per task), archived with the change.
- One local commit per task on `ralph/<change>`, never a push (ARBEITSREGELN §5 exception). `RALPH_NO_COMMIT=1` disables the commits.
- Permissions come from `.claude/settings.json` (allowlist; `git push`, `git reset --hard`, `rm -rf` denied); no `--dangerously-skip-permissions`.
- Backend tests use the test DB `musicvoting_test`; UI checks run on an isolated stack (backend 8180, frontend 4300) via `playwright-cli`. Port 4200 stays the host's.
- Afterwards: review the `ralph/<change>` branch and the progress log, then merge/push only after asking.

## Permanent pitfalls

- **`PartyEntity` vs `Party`** — `Party.java` is the in-memory representation used by `PartyRegistry`. `PartyEntity.java` is the separate Panache entity for the `party` DB table. They are intentionally separate; do not merge them.
- **`pom.xml`** already includes `quarkus-hibernate-orm-panache`, `quarkus-jdbc-postgresql`, and `com.google.zxing`. Do not add duplicates.
- **MoM files** under `hugo/content/project/mom/` have wrong years in the 2025-12-15 meeting (typos). Do not trust those dates.

## Language

User-facing strings are in **German**. Preserve them verbatim in specs, tests, and code:

- `"Nicht erlaubt."`
- `"Zu viele Anfragen — bitte kurz warten."`
- `"Song ist schon in der Warteschlange."`
- `"Warteschlange ist leer"`

## Docker / local dev

PostgreSQL runs via Docker Compose:

```bash
cd musicvoting && docker compose up -d
```

DB: `musicvoting`, user: `musicvoting`, password: `musicvoting`, port: `5432`.
Schema is initialized from `musicvoting/backend/setup.sql` on first start.

## Open questions (unresolved, do not assume)

_None currently._

### Resolved (kept for history)

- ~~Empty queue: web spec says stop/pause; Swift spec says play random Top-Charts. Which is canonical?~~ **Auto-refill.** While a song plays and nothing else is queued, the server refills the queue: default playlist → similar songs (artist top-tracks) → Top-Charts playlist → Spotify search. Auto-filled songs sort below guest adds. "Warteschlange ist leer" only when every source yields nothing. See `playback/spec.md` "Empty Queue Behavior" and `provider/spec.md`.

- ~~Blocklist: case-insensitive substring matching? Partial word matching?~~ **Whole word, case-insensitive** ("live" blocks "(Live)" but not "Oliver"). Entries are words, artists (Spotify artist ID) and songs (track URI), stored in `blocklist_entry`. See `host/spec.md` "Host Manages Party Blocklist" and change `add-party-blacklist`.

- ~~Web-app join via 5-digit code — supported or QR only?~~ **Both.** The `code-input` page accepts a typed 5-digit code (digit boxes) and there is a `join/:pin` route; QR scanning opens that same route. See `guest/spec.md` "Join via QR Code".
- ~~Guest identity persistence mechanism (localStorage, cookie, or DeviceId)?~~ **DeviceId.** A persistent `deviceId` UUID stored in localStorage + a 1-year cookie (web) and UserDefaults (iOS). See `voting/spec.md` "Persistent Device Identity".
