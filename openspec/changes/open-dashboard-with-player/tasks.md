# Tasks

Backend tests: `cd musicvoting/backend && ./mvnw test` (needs `cd musicvoting && docker compose up -d`).
Frontend tests: `cd musicvoting/frontend && npx ng test --watch=false --browsers=ChromeHeadless` (set `CHROME_BIN` to the local Chrome/Chromium if Karma cannot find one).

## 1. Frontend

- [x] 1.1 `party-ready.ts` `openPlayer()` for every provider: open `/dashboard?partyId=…` in a new tab, then navigate this tab to `/startpage` (design D1, D2). Comments explain why the player stays. Tests in `party-ready.spec.ts`: Spotify and local party → `window.open` with the dashboard URL and `_blank`, router navigates to `/startpage` with the party id; blocked pop-up (`window.open` returns null) → still navigates

## 2. Docs and verification

- [x] 2.1 Hugo `docs/anleitung.md`: local folder start and "Musik auf den Monitor/TV bringen" describe player tab + dashboard tab. README files unchanged (check)
  - Also fixed the outdated step 6 (music starts with Play in the dashboard, "Party starten" only when sound is blocked)
- [x] 2.2 Manual check in Firefox with the test folder and with a Spotify party: click opens the dashboard tab, the player tab plays after Play in the dashboard. Verify: Miriam confirms
  - 2026-12-01: confirmed by Miriam ("passt"); the Spotify party is checked live after deployment
- [x] 2.3 All backend and frontend tests pass, `openspec validate open-dashboard-with-player --strict` passes
  - 2026-12-01: frontend 494/494; no backend change (273/273 on this branch); validate --strict ok
