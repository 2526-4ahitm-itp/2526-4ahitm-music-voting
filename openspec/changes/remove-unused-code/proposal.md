# Proposal: Remove unused code

## Why

A cleanup pass on 2026-12-13 found code that no client uses and that no spec describes. Dead code still has to be read, tested and kept up to date, and one of the leftovers is risky: `POST …/track/saveToPlaylist` deletes the whole party queue and replaces it with the posted tracks, and no client calls it.

## What Changes

- **BREAKING (unused API)** Remove the endpoint `POST /api/party/{partyId}/track/saveToPlaylist` (host only). The web frontend never calls it and no spec covers it. There is no replacement; clients manage the queue with `addToPlaylist`, `remove` and `vote` as before.
- Remove `overwritePlaylist` from the music provider abstraction and from its Spotify and local implementations, together with its two backend tests and its row in the Hugo API reference.
- Remove the Angular server-side rendering (SSR) leftovers in the frontend. SSR is neither built (`angular.json` has no server entry) nor deployed (the Docker image serves only the browser build through nginx). This removes the server entry files, the SSR route config, the packages `@angular/ssr`, `@angular/platform-server`, `express`, `@types/express` and the npm script `serve:ssr:spotify-angular-player`.
- Remove the unused method `startParty()` of the host dashboard. It only forwards to `onPlayPause()`, which the play button already calls; its test is changed to call `onPlayPause()`.
- Kept on purpose: the redirect route `select-blacklist` → `select-blocklist`, so old links keep working.

## Capabilities

### New Capabilities
_None._

### Modified Capabilities
_None._ No spec describes the removed endpoint, SSR or the removed method, and no observable behavior described in `openspec/specs/` changes. The change therefore sets `skip_specs: true`.

## Impact

- **Backend:** `TrackResource`, `MusicProvider`, `SpotifyMusicProvider`, `LocalMusicProvider`, `TrackResourceTest`.
- **Frontend:** SSR files, `package.json` / `package-lock.json`, host dashboard component and its test. The production build output (`dist/…/browser`) stays the same.
- **iOS:** not checked and out of scope (decided by the team member on 2026-12-13).
- **DB schema:** not affected.
- **Hugo docs:** `hugo/content/dev/api-reference.md` loses the `saveToPlaylist` row.
- **Slides:** `hugo/content/slides/index.md` is not affected.
- **README files:** not affected (none mention SSR or `saveToPlaylist`).
- **Deployment:** not affected; the Docker image already serves only the browser build.
