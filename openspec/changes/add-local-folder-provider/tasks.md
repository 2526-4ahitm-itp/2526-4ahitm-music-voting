# Tasks

Backend tests: `cd musicvoting/backend && ./mvnw test` (needs `cd musicvoting && docker compose up -d`).
Frontend tests: `cd musicvoting/frontend && npx ng test --watch=false --browsers=ChromeHeadless` (set `CHROME_BIN` to the local Chrome/Chromium if Karma cannot find one).
Test audio: generate short licence-free files (sine tones, silence) with known tags. No real songs in the repository.

## 1. Spike: fingerprint and tags in the browser (design D16, D5)

- [x] 1.1 Generate test audio files in the frontend test assets: MP3 with ID3 tags and an embedded cover, MP3 without tags, WAV without tags, FLAC, M4A, a corrupt file, plus a README that explains how they were made. Verify: every file plays in Chrome
  - Done in the spike with `ai/scratch/local-folder-spike/gen.mjs` (MP3 with tags and cover, MP3 without tags, "Künstler - Titel" MP3, WAV, corrupt file, non-audio file). FLAC/M4A were not generated (no native encoder in the devbox); they go into the manual browser test. The generator moves into the frontend test assets in task 5.3
- [x] 1.2 Try `music-metadata` (browser build) and a Chromaprint WebAssembly build in Chrome, Edge, Firefox and Safari: read the tags, fingerprint the first 120 s via WebAudio, measure the time per file. Write the result (chosen packages, timings, browser issues) into `design.md` → Open Questions. Verify: the same file gives the same fingerprint in all four browsers
  - 2026-12-01: Chromium tested automatically, Firefox ESR (Linux) manually by Miriam (found and fixed the silent-WAV bug, see 8.4). Edge and Safari not available; Miriam's decision: assume they work and check them live after deployment
- [x] 1.3 Decide plan A or plan B (D16) with Miriam. → Plan A with `@unimusic/chromaprint` (Miriam: "do the whole change", 2026-11-30); the manual test in Edge/Firefox/Safari runs in parallel via the spike artifact. If plan B: add a task group for `fpcalc` in the backend image and a PCM upload endpoint before continuing

## 2. Database (design "Schema changes")

- [x] 2.1 `musicvoting/backend/setup.sql` and `deployment/k8s/01-postgres.yaml`: tables `local_track` and `track_recognition_cache` as in the design, with comments. Verify: a fresh local DB has both tables, and deleting a party deletes its `local_track` rows
- [x] 2.2 `ProviderKind.LOCAL`; `POST /api/party` accepts `{"provider":"local"}` (party spec "Party Created via Explicit API Call"). Tests (in `LocalPartyTest`): a local party is created with both PINs and provider `local`; an unknown provider still returns 400

## 3. Backend: catalogue and recognition

- [x] 3.1 Panache entities `LocalTrack` and `TrackRecognitionCache`, kept separate from `Party`/`PartyEntity` (CLAUDE.md pitfall)
- [x] 3.2 Host-PIN-protected endpoint to upload the catalogue in batches (≤ 200 entries: file key, checksum, MIME type, playable flag, duration, tag/name values, optional 200 px cover). Upserts by `(party_id, file_key)`, applies the 5000 limit (D8) and marks duplicates by checksum (D7). Tests: upload twice gives no duplicates; entry 5001 is rejected with a flag for the hint; missing PIN → 401
- [x] 3.3 Reattach endpoint: the TV sends the current file keys; unknown keys become `MISSING`, returning ones become `OK` again (D6). Tests: a removed file becomes `MISSING` and disappears from search; the queue stays unchanged
- [x] 3.4 Fingerprint endpoint plus `AcoustIdClient` with a process-wide queue at ≤ 3 requests/s, cache lookup by checksum, choice of recording by duration and album tag, and a `HOST` entry never overwritten (D5, D9). Tests with a mocked AcoustID: a cache hit sends no request; 10 jobs take ≥ 3 s; a match overwrites `TAG`/`FILENAME` but not `HOST`; no match keeps the values; without `ACOUSTID_API_KEY` the status reports "not configured"
- [x] 3.5 Duplicate detection by AcoustID recording ID after a match (the lossless file becomes the primary, D7). Test: MP3 and WAV of the same recording → one visible entry, one `DUPLICATE`
- [x] 3.6 Cover: serve the stored thumbnail at `/api/party/{id}/local/tracks/{trackId}/cover`; otherwise store the Cover Art Archive URL from the release group (D10). Tests: a thumbnail is served with `image/jpeg`; without a thumbnail and without a release group the cover field is empty
- [x] 3.7 `PATCH /api/party/{id}/local/tracks/{trackId}` for host corrections (D9) and the SSE event `local-catalog-updated`. Tests: the correction makes an `UNKNOWN` song visible; no cache row is written; no PIN → 401; the SSE event reaches only this party

## 4. Backend: provider, playback, refill, blocklist

- [x] 4.1 `LocalMusicProvider` with search over visible tracks (artist/title/album, case-insensitive) and an empty search returning 10 random visible tracks (search spec). `MusicProviderFactory` maps `LOCAL` (D1). Tests: "queen" finds the song; `UNKNOWN`/`UNPLAYABLE`/`MISSING`/`DUPLICATE` are never returned; another party's folder is never returned
- [x] 4.2 Play, pause, resume and next emit `local-play {trackId, positionMs}`, `local-pause` and `local-resume`; the advance commits when `local-play` is sent, `POST .../local/player/ready` returns the song to resume; `.../local/playback/failed` hides the track and advances (D11). Tests: skip emits `local-play` for the next entry and `track-changed`; a failed track becomes invisible and the next song starts; the advance stays idempotent as for Spotify
- [x] 4.3 Playback device readiness: a local party counts as having no active device until the TV reports "Party starten" (D12). Test: play controls report no device before the start click and are available after it
- [x] 4.4 `refillQueue` for local parties: a random visible, unplayed, not queued track; the played set resets when exhausted; "Warteschlange ist leer" only if nothing is visible (D13). Tests: three refills give three different unplayed songs; an empty folder gives the empty state
- [x] 4.5 Blocklist for local parties: artist entries by normalised name including "feat." splitting, song entries as `local:<trackId>`, artist search over the catalogue (D14). Tests: blocking "Helene Fischer" blocks "Helene Fischer feat. Kerstin Ott"; "Hélène" matches "Helene"; word entries behave as before

## 5. Frontend: setup flow

- [x] 5.1 "Party erstellen": "Lokaler Ordner" is selectable with "Musik von deinem Computer – ohne Spotify." and leads to `/select-folder` (host spec). Update `create-party.spec.ts`: three options shown, YouTube disabled, local leads to `/select-folder`
- [x] 5.2 `FolderAccessService` with both paths (D3): `showDirectoryPicker({mode:'read'})` plus the IndexedDB handle when available, otherwise `<input webkitdirectory>`. Recursive listing of audio files, `canPlayType` per MIME type, 5000 limit. Tests with fake handles and FileLists: both paths produce the same list; non-audio files are ignored; there is no write call anywhere in the service
- [x] 5.3 `RecognitionService`: reads tags and parses names (`Künstler - Titel`, `Künstler/Album/NN Titel`), computes the checksum (first 1 MB + size) and the 200 px cover, uploads in batches, then fingerprints in the background with limited parallelism (D4, D5). Tests: name parsing table (at least 8 patterns); upload batching of 450 entries → 3 requests; fingerprinting pauses while a track is starting
- [x] 5.4 Page `select-folder` ("Musikordner wählen"): choose the folder, progress (read / recognised / unknown), "Weiter" enabled as soon as one song is visible, the hint for over 5000 songs and for the missing AcoustID key; then to `select-blocklist`. Follow DESIGN.md (stage look, ≥ 52 px primary button) and show screenshots to Miriam before committing. Tests: "Weiter" is disabled with 0 visible songs and enabled with 1; both hint texts are shown verbatim
- [x] 5.5 Song list with correction (shared component): filter "Alle / Unbekannt / Probleme", reasons "Unbekannt", "In diesem Browser nicht abspielbar", "Datei fehlt", "Doppelt"; edit artist/title/album; labelled inputs and `role="alert"` errors (web-ui spec). Used on `select-folder` and on the host page "Songs bearbeiten" (`/songs`, from the host menu). Tests: saving sends the PATCH with the host PIN; reason labels render; an inline error is shown on failure
- [x] 5.6 Blocklist setup for local parties: artist search shows folder artists (D14). Test: the search calls the local artist search for a local party

## 6. Frontend: TV player and clients

- [x] 6.1 `LocalPlayerService` on `/startpage`: `<audio>` with object URLs, handles `local-play`/`local-pause`/`local-resume`, reports started/ended/failed, resumes at the given position (D11). Tests with a fake audio element: `local-play` sets the source and position; `ended` calls next; an `error` calls failed
- [x] 6.2 Reattach and start overlay on the TV: "Zugriff erlauben" (remembered handle) or "Musikordner erneut wählen", plus "Party starten"; one click unlocks audio and reattaches (D6, D12). Screenshots to Miriam before committing (TV page). Tests: Chrome path shows "Zugriff erlauben"; the fallback path shows "Musikordner erneut wählen"; after the click the readiness call is sent
- [x] 6.3 Guest and host views: local covers (thumbnail URL, Cover Art Archive URL or placeholder) and `local-catalog-updated` refreshes open search results. Tests: the cover fallback for a local track without an image shows the placeholder; the SSE event triggers a new search
- [x] 6.4 Host menu: "Songs bearbeiten" entry opens the correction list (5.5) on the phone (`/songs`). Test: the entry is shown only in local parties

## 7. iOS

- [x] 7.1 Host menu (the iOS app has no provider choice screen): "Lokaler Ordner" shown disabled with "Nur am Computer möglich". Backend-relative cover URLs resolve against the backend (`BackendConfiguration.imageURL`, test in `BackendConfigurationTests`). Not compiled here (no Xcode in the Superbox). Original wording: Party creation: "Lokaler Ordner" disabled with "Nur am Computer möglich" (local-library spec). Guest search and add work with `local:` URIs and local cover URLs. Tests in the existing view-model tests: the option is disabled; a local search result is decoded and can be added

## 8. Deployment and docs

- [x] 8.1 Backend config `acoustid.api-key` from env `ACOUSTID_API_KEY` (optional), plus a User-Agent for MusicBrainz/AcoustID. `deployment/k8s/02-backend.yaml` references a secret key `acoustid-api-key` as optional. Verify: the backend starts without the secret
- [x] 8.2 Miriam: register an AcoustID application, create the secret in the cluster from her laptop, and confirm that recognition by fingerprint works live
  - Done 2026-11-30: application registered by Miriam; live check in the devbox with the key as env var: a tagless `track07.mp3` (CC-BY "Monkeys Spinning Monkeys" by Kevin MacLeod) was recognised as "Kevin MacLeod – Monkeys Spinning Monkeys" and found by guest search. Two bugs fixed on the way (no `compress` meta; second lookup without album data when names are missing; API errors no longer cached as "no match").
  - 2026-12-01: secret `acoustid-credentials` (key `api-key`) created by Miriam in `student-it220241`; verified to exist and to match the locally tested key
- [x] 8.3 Docs: `README.adoc`, backend/frontend README (new env var, local party), Hugo `dev/` (API: catalogue, correction, playback events) and `docs/` (user guide "Lokaler Ordner"), `PRODUCT.md` (provider list, Premium no longer mandatory for local parties), `CLAUDE.md` stack/pitfalls if needed
- [x] 8.4 Manual check in all four desktop browsers with the test folder (Chromium done automatically on 2026-11-30 with `ai/scratch/local-folder-spike/e2e.mjs`: folder via the webkitdirectory path, recognition, start click, guest add, skip, pause/resume, cover; Firefox/Edge/Safari still open): choose the folder, search as a guest, like, skip, pause, reload the TV mid-song, correct an unknown song
  - 2026-12-01 Firefox ESR (Linux): "Party starten" always failed with "Der Browser hat die Wiedergabe blockiert". Cause: the silent unlock WAV had an empty data chunk, which Firefox rejects with NotSupportedError. Fixed with 0.05 s of real silence in `SILENT_WAV` plus a regression test in `local-player.spec.ts`
  - Edge and Safari not tested before archive (no device available); Miriam's decision 2026-12-01: check them live after deployment
- [x] 8.5 All backend and frontend tests pass (2026-11-30: backend 263/263, frontend 474/474, `ng build` ok)
