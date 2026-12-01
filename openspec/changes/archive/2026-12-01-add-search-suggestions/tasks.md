# Tasks

Backend tests: `cd musicvoting/backend && ./mvnw test` (needs `cd musicvoting && docker compose up -d`).
Frontend tests: `cd musicvoting/frontend && npx ng test --watch=false --browsers=ChromeHeadless` (set `CHROME_BIN` to the local Chrome/Chromium if Karma cannot find one).

## 1. Backend

- [x] 1.1 `MusicProvider.suggestTracks(party, guest)` with a default empty result and `GET /api/party/{id}/track/suggestions[?audience=guest]` in `TrackResource` (design D1). Tests (in `LocalPartyTest`, which calls the endpoint over HTTP): the endpoint returns `tracks.items`; an unknown party gives 404 like the search
- [x] 1.2 `LocalMusicProvider.suggestTracks` (design D2): random visible tracks minus queued/playing ones, max. 10, blocklist handling shared with `searchTracks`. Tests in `LocalPartyTest`: 15 visible with 2 queued → ≤ 10 items, none of the queued URIs; `UNKNOWN`/`DUPLICATE`/`MISSING`/`UNPLAYABLE` never returned; a banned artist is removed for `guest=true` and flagged `blocked` for the host; all visible queued → empty list
- [x] 1.3 `SpotifyMusicProvider.suggestTracks` (design D3): extract `refillSources`, collect up to 10 unqueued URIs in chain order, stop early, metadata via `/v1/tracks?ids=` with per-id fallback, blocklist via `markBlockedSearchResults`/`hideBannedArtistResults`, `wasUsedForRefill` untouched. Unit tests with stubbed sources in `SpotifySuggestionsTest` (static helper `collectSuggestionUris`): first source with 12 songs → 10 from it, later sources not called; queued URIs skipped; empty first source → second source used; refill memory unchanged
- [x] 1.4 60 s per-party cache for Spotify suggestions; queue filter and blocklist applied after the cache (design D4). Tests: two calls within 60 s ask the sources once; a song queued after the first call is not in the second result

## 2. Frontend

- [x] 2.1 `TrackApi.suggestTracks({ guest })` in `services/spotify-tracks.ts`. Test: calls `/api/party/{id}/track/suggestions` with `audience=guest` for the guest page, without for the host
- [x] 2.2 Guest page `/voting` (design D5, D6): `suggestMode` on focus of the empty field, label "Vorschläge", result rows reused, close button "Vorschläge schließen" + Escape, empty text "Keine Vorschläge – such einfach nach einem Song.", failed request → queue without toast. Follow DESIGN.md. Tests in `voting-comp` specs: focus loads suggestions and shows "Vorschläge"; typing switches to search results; "Vorschläge schließen" and Escape show the queue; empty result shows the text verbatim; error → queue shown, no toast; "+" on a suggestion calls the normal add
- [x] 2.3 Host dashboard: same behaviour with the host request (no `audience=guest`, blocked songs greyed out with "Nicht erlaubt."). Tests in `host-stage-pages.dom.spec.ts` ("dashboard suggestions"): focus loads suggestions; a blocked suggestion shows "Nicht erlaubt." with a disabled "+"; close shows the queue
- [x] 2.4 Screenshots of guest page and dashboard with suggestions (local party with `~/Downloads/MusicVoting-Testordner`) to Miriam before committing. Verify: Miriam approves
  - Instead of screenshots Miriam looked at it live on localhost:4200; approved 2026-12-01 ("passt")

## 3. Docs and verification

- [x] 3.1 Hugo `dev/api-reference.md` (new endpoint, response shape, sources per provider) and `docs/anleitung.md` (guests: tap into the search field for suggestions). README files unchanged (checked)
- [x] 3.2 Manual check: local party and Spotify party, guest and host, suggestions appear on focus, add works, closing works. Verify: noted here with date
  - 2026-12-01: local party checked against the dev backend (`GET …/suggestions?audience=guest` on Miriam's test party: 5 folder songs, the 2 queued ones left out, no `hiddenHint`). UI checked by Miriam (local party). Spotify party not tested before archive; checked live after deployment
- [x] 3.3 All backend and frontend tests pass, `openspec validate add-search-suggestions --strict` passes
  - 2026-12-01: backend 273/273, frontend 492/492, `ng build` ok, validate --strict ok

## Workflow follow-up

- Builds on the search spec text of `add-local-folder-provider` (archived 2026-12-01). Merge `feat/add-local-folder-provider` first; this branch starts from it.
