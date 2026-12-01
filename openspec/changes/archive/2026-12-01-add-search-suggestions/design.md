# Design: Suggestions when the search field is focused

## Context

- Backend search: `TrackResource.search` (`GET /api/party/{id}/track/search?q=&audience=guest`) delegates to `MusicProvider.searchTracks(party, query, guest)`.
  - `LocalMusicProvider.searchTracks` already returns 10 random visible tracks for a blank query (`LocalLibraryService.randomVisible`) and applies the blocklist per track.
  - `SpotifyMusicProvider.searchTracks` calls `/v1/search`; a blank query is not supported. Blocklist post-processing: `markBlockedSearchResults` + `hideBannedArtistResults`.
  - `SpotifyMusicProvider.refillQueue` builds the source chain: default playlist → `getSimilarTrackUris` (top tracks of `party.seenArtistIds()`, i.e. only artists guests added manually) → Top-Charts playlist → artist search → broad search. Each source returns URIs only; metadata comes from `fetchTrackMetadata` (`/v1/tracks/{id}`), one call per track.
- Frontend: `voting-comp` (guest `/voting`) and `host-dashboard` each have a search field; `isSearchMode` is true while the field holds text, then results replace the queue. `TrackApi.searchTracks` in `services/spotify-tracks.ts`.
- No DB schema change: `setup.sql` stays as it is.

## Goals / Non-Goals

**Goals:**
- One endpoint that returns suggestions in the search response shape, so the frontend can render them with the existing result rows (+, like, "Nicht erlaubt.").
- Spotify suggestions without the Recommendations API and with a bounded number of Spotify calls.

**Non-Goals:**
- iOS (its empty search view keeps Top Charts / random folder songs).
- Personalised suggestions per guest, learning from likes.
- Changing the auto-refill itself.

## Decisions

### D1 — New endpoint instead of `search?q=`
`GET /api/party/{id}/track/suggestions[?audience=guest]` → `MusicProvider.suggestTracks(party, guest)` (default: `{"tracks":{"items":[]}}`). Same JSON shape as search.
*Rejected:* blank `q` on the search endpoint — iOS already uses the blank search for Top Charts, and mixing both meanings would make the iOS behaviour change by accident.

### D2 — Local: reuse the random catalogue query, minus queued songs
`LocalMusicProvider.suggestTracks` takes `randomVisible(partyId, 30)`, removes tracks whose `local:<id>` URI is in the queue (waiting or playing), keeps 10, and runs the same blocklist handling as `searchTracks` (extract the per-track loop into a shared helper). Random on every request: tapping again shows other songs, which is useful for browsing a folder.

### D3 — Spotify: refill chain, collected until 10
`SpotifyMusicProvider.suggestTracks` asks the same suppliers as `refillQueue` (extract the list into `refillSources(party, pe)`), in order, and collects URIs that are not queued and not already collected until there are 10 candidates (stop early; later sources are not called). The search backstops are only reached when the first three yield nothing. Metadata: `GET /v1/tracks?ids=` for up to 10 ids in one call; if that fails (e.g. a 403 for restricted apps), fall back to `fetchTrackMetadata` per id. The items are wrapped as `{"tracks":{"items":[…]}}` and go through `markBlockedSearchResults` and, for guests, `hideBannedArtistResults` (with an empty query, so no `hiddenHint` for an artist is produced). The played-songs memory of the refill (`wasUsedForRefill`) is not changed by suggestions.
*Rejected:* `/v1/recommendations` (404 for new apps); Top Charts only (ignores the party).

### D4 — Short server cache for Spotify
Spotify suggestions are cached per party for 60 s (in-memory map `partyId → (time, items before blocklist filtering)`); the queue filter and the blocklist are applied on every request, so a newly queued or blocked song disappears at once. Many guests tapping the field at the same time cost one chain of Spotify calls. Local suggestions are not cached (one DB query).

### D5 — Frontend state: `suggestMode`
Both pages get `suggestMode` (signal on the guest page, field on the dashboard): set on `focus` of the empty field, cleared by typing (search mode wins), "Vorschläge schließen", Escape, and leaving the page. No close on `blur`: on iOS Safari a tap on "+" blurs the field before the click arrives and would close the list under the finger. The suggestions list reuses the search result rows and the add/like handlers; the label is "Vorschläge". Loading state uses the existing spinner; a failed request silently leaves `suggestMode` (optional feature, D1 in spec). The close button replaces the clear button at the same place, same size (≥ 44 px), icon `x`.

### D6 — Add from suggestions counts as a guest add
The add goes through the existing add endpoint (rate limit, blocklist, "Song ist schon in der Warteschlange."). It is a normal guest add, not an auto-fill, so it sorts like any guest song.

## Risks / Trade-offs

- [Spotify `/v1/tracks?ids=` restricted for the app] → per-id fallback (max. 10 calls, cached 60 s).
- [Top-Charts playlist is editorial and may 404 for new apps] → chain falls through to the search backstops, like the refill.
- [Random local suggestions can repeat] → acceptable; the guest can tap again or search.
- [Suggestion list hides the queue while the field is focused] → closes with one tap or Escape and on typing; the queue is the default whenever the field is not focused at page load.

## Migration Plan

No schema or data migration. Deploy with the normal workflow; rollback = previous image.
