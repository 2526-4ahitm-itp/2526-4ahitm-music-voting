# Tasks: Remove unused code

## 1. Backend: remove `saveToPlaylist` (D1)

- [x] 1.1 Remove `saveToPlaylist()` from `TrackResource` and any import that becomes unused
- [x] 1.2 Remove `overwritePlaylist()` from `MusicProvider`, `SpotifyMusicProvider` and `LocalMusicProvider` (keep the shared helpers, they are used elsewhere) — also removed two imports that were already unused (`Vote` in SpotifyMusicProvider, `UUID` in SpotifyMusicProviderTest)
- [x] 1.3 Remove the two `saveToPlaylist_*` tests and their section comment from `TrackResourceTest`
- [x] 1.4 Remove the `/saveToPlaylist` row from `hugo/content/dev/api-reference.md`
- [x] 1.5 Run `cd musicvoting/backend && ./mvnw test` — all green
- [x] 1.6 Commit (after asking): `refactor(backend): remove unused saveToPlaylist endpoint`

## 2. Frontend: remove SSR leftovers (D2)

- [x] 2.1 Delete `src/server.ts`, `src/app/app.config.server.ts`, `src/app/app.routes.server.ts`
- [x] 2.2 `npm uninstall @angular/ssr @angular/platform-server express @types/express` and remove the script `serve:ssr:spotify-angular-player` from `package.json`
- [x] 2.3 Run `npm run build` — succeeds and still writes `dist/spotify-angular-player/browser`
- [x] 2.4 Run `npx ng test --watch=false --browsers=ChromeHeadless` — all green
- [x] 2.5 Commit (after asking): `chore(frontend): remove unused SSR setup`

## 3. Frontend: remove `HostDashboard.startParty()` (D3)

- [x] 3.1 Remove `startParty()` from `host-dashboard.ts`
- [x] 3.2 Change the test in `host-dashboard.spec.ts` to call `onPlayPause()` and rename the `describe` block to "onPlayPause"
- [x] 3.3 Run the frontend tests — all green
- [x] 3.4 Commit (after asking): `refactor(frontend): remove unused startParty alias`

## 4. Verify

- [x] 4.1 Manual check in the browser: create a Spotify party and a local folder party, add a song, play/pause from the dashboard
- [x] 4.2 `openspec validate remove-unused-code`
