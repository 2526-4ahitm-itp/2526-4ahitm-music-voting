# Proposal: Suggestions when the search field is focused

## Why

On the guest page and on the host dashboard the empty search field only shows the queue. Guests who do not know what to wish for get no help, and in a local folder party they do not know which songs are in the folder at all. Miriam's request (2026-12-01, while testing `add-local-folder-provider`): when someone taps into the search field, suggestions appear. For a local folder they come from the music folder; for Spotify from Spotify. The Spotify "Recommendations" API is no longer available for apps created after November 2024, so Spotify suggestions use the same sources as the queue auto-refill (decision by Miriam, 2026-12-01).

## What Changes

- New endpoint `GET /api/party/{id}/track/suggestions` (same response shape as `GET .../track/search`, optional `audience=guest`). Not breaking: the search endpoint is unchanged.
- Local folder party: up to 10 random guest-visible songs from the folder that are not already waiting in the queue.
- Spotify party: up to 10 songs from the auto-refill chain: default playlist of the party → top tracks of the artists guests added → Top-Charts playlist → search fallbacks. Songs already in the queue are left out. The result is cached per party for a short time so repeated taps do not cost extra Spotify calls.
- The blocklist applies like in the search: guests never see songs by a banned artist; blocked songs are shown greyed out with "Nicht erlaubt." for the host.
- Web guest page `/voting` and host dashboard: focusing the empty search field shows the suggestions under the label "Vorschläge" in place of the queue. Typing switches to normal search results. A button "Vorschläge schließen" or Escape shows the queue again. Suggestions can be added (+) and liked (if queued) exactly like search results.
- iOS is not changed (the dedicated search view already shows Top Charts / random folder songs when empty).

## Capabilities

### New Capabilities

_None._

### Modified Capabilities

- `search`: "Empty Search Shows Top Charts" no longer forbids a request on the web guest page; new requirement "Focused Empty Search Field Shows Suggestions" (sources per provider, blocklist, queue filter, closing).

## Impact

- **Backend:** `MusicProvider` gets a suggestions method; `LocalMusicProvider` and `SpotifyMusicProvider` implement it (Spotify reuses the refill sources); `TrackResource` gets the new endpoint. Tests in the existing provider/resource test classes.
- **Frontend:** `voting-comp` (guest page) and `host-dashboard` show the suggestions; `spotify-tracks.ts` gets the API call. Specs for both pages.
- **iOS:** not affected.
- **DB schema:** not affected (`setup.sql` unchanged).
- **Docs:** Hugo `dev/api-reference.md` (new endpoint), `docs/anleitung.md` (guest guide). README files are not affected.
- **Slides:** `hugo/content/slides/index.md` does not become wrong.
- **Depends on** `add-local-folder-provider` (local folder parties); this change is archived after it.
