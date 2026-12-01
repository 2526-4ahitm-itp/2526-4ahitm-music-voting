## Context

Today every party is backed by Spotify:

- **Backend:**
  - `domain/ProviderKind.java` knows `SPOTIFY` and `YOUTUBE`.
  - `provider/MusicProviderFactory.java` returns `SpotifyMusicProvider` (YouTube throws).
  - All queue, search, play and refill calls in `endpoints/TrackResource.java` go through the `provider/MusicProvider.java` interface.
  - Queue, likes, the currently playing entry and DB-computed progress live in PostgreSQL (`queue_entry`, `vote`, `party.currently_playing_entry_id`, `party.playback_started_at`, `party.paused_position_ms`) and are pushed to clients over SSE (`track-changed`, queue updates).
  - The blocklist (`BlocklistService`, `blocklist_entry`) blocks words, artists by Spotify artist ID and songs by track URI.
- **Frontend:**
  - `pages/create-party` offers the provider choice.
  - Spotify login → `pages/select-playlist` → `pages/select-blocklist` → `pages/party-ready` (go live).
  - The TV player `pages/startpage` plays audio through the Spotify Web Playback SDK (`services/spotify-player.ts`). Song end on the SDK triggers `POST /api/.../next`.
- **iOS:** mirrors guest and host. Party creation offers the providers like the web.

The audio for a local party exists only on the laptop that runs the TV player. The backend cannot read it. Guests' search, however, runs in the backend.

## Goals / Non-Goals

**Goals:**
- **Local source:** a party can use a folder on the TV laptop as its only music source, in every desktop browser.
- **Recognition without changes:** songs are recognised (tags, name, fingerprint) without ever modifying files; even nameless files become findable.
- **Behaviour unchanged:** guests, likes, queue order, pause, skip, progress, blocklist words and the empty-queue refill behave as in Spotify parties.
- **Survives reloads:** a TV reload neither loses the recognition nor stops the party.

**Non-Goals:**
- Mixing Spotify and local songs in one party.
- Uploading or streaming audio to the server, or playing audio on guest/host phones.
- AI clean-up of messy names. That is a separate change, `add-ai-track-cleanup`.
- Creating a local party on iPhone/iPad (no folder access there).
- Keeping host corrections across parties (there are no host accounts).

## Decisions

### D1 — New provider kind `LOCAL` behind the existing `MusicProvider` interface
- **What:** add `ProviderKind.LOCAL`; `MusicProviderFactory` returns a new `LocalMusicProvider`.
  - Search, `getTrack` and `refillQueue` read the party's `local_track` catalogue.
  - Play, pause, resume and next emit SSE commands to the TV instead of calling an external API.
  - Queue, vote and progress logic stays in the shared DB code.
- **Rejected:**
  - a separate code path next to the provider interface (duplicates queue/advance logic);
  - treating local files as a "Spotify-like" external service (there is no server API).

### D2 — Audio stays on the TV laptop; the backend only knows metadata
- **What:** the TV browser plays files through an `<audio>` element with an object URL of the `File`. The backend never receives audio.
- **Rejected:** uploading files (GBs per party, storage and copyright problems, slow).

### D3 — Folder access: variant C (read-only everywhere, remembered in Chrome/Edge)
- **What:**
  - Feature-detect `window.showDirectoryPicker`.
    - **Chrome/Edge:** call it with `{ mode: 'read' }` and store the `FileSystemDirectoryHandle` in IndexedDB. After a reload, `queryPermission`/`requestPermission` needs one click ("Zugriff erlauben").
    - **Firefox/Safari:** use a hidden `<input type="file" webkitdirectory multiple>`, which is also read-only. After a reload the host picks the folder again.
  - Both paths produce the same list of `{relativePath, size, lastModified, File}` and feed the same re-attach step (D6).
  - No API with write access is ever requested, so renaming is technically impossible.
- **Rejected:**
  - copying files into OPFS (duplicates GBs into browser storage, quota limits);
  - Chrome-only (the requirement is "all browsers").

### D4 — File identity: `file_key` = relative path + size; `content_hash` for the cache
- **What:**
  - `file_key` (`relativePath|size`) re-attaches files quickly after a reload without reading them.
  - `content_hash` (SHA-256 of the first 1 MB + size, computed in the browser) is the key of the global recognition cache. It finds the same file under another name.
  - Paths never leave the party scope; the cache stores no path.
- **Rejected:**
  - a full-file SHA-256 (too slow for thousands of large WAVs);
  - the fingerprint itself as the cache key (fuzzy, not exact-match).

### D5 — Recognition pipeline: fast first, exact later
1. **Browser, immediately:** read tags with `music-metadata` (ID3, Vorbis, MP4, RIFF INFO) including the embedded cover. Parse file and folder names (`Künstler - Titel`, `Künstler/Album/NN Titel`). Upload the catalogue in batches, so guests can search within seconds.
2. **Browser, background:**
   - compute the Chromaprint fingerprint (first ~120 s, decoded with WebAudio) per file;
   - send `{trackId, fingerprint, duration, contentHash}` to the backend;
   - process at most a few files in parallel so playback on the same laptop does not stutter.
3. **Backend:**
   - check `track_recognition_cache` by `content_hash`. On a miss, put the job in a single process-wide queue that calls AcoustID `lookup` (meta `recordings releasegroups`) at ≤ 3 requests/s for all parties together;
   - choose the recording whose duration is closest to the file, preferring one that matches the album tag;
   - store artist, title, album, MusicBrainz release-group ID and the source `FINGERPRINT`; write the cache;
   - push a `local-catalog-updated` SSE event.
4. **Results:**
   - fingerprint and tags agree → the entry is confirmed;
   - they differ → the fingerprint wins (source `FINGERPRINT`);
   - no AcoustID match → tags or file name stay;
   - nothing usable → `UNKNOWN`.
5. **Without `ACOUSTID_API_KEY`:** steps 2–3 are skipped and the host sees a hint.
- **Rejected:**
  - fingerprinting only files without tags (wrong tags would stay; the user chose "every song");
  - calling AcoustID from the browser (exposes the key, no shared rate limit).

### D6 — Re-attach after reload without rescanning
- **What:** after a reload the TV gets the file list again (one click, D3) and matches it to `local_track.file_key`.
  - Matched files are immediately playable. New files go through D5.
  - Missing files are marked `MISSING` and hidden from guests.
  - Queue, likes and the current song are untouched, because they live in the DB.
  - The currently playing song resumes at `paused_position_ms` or the DB-computed position, like the Spotify re-registration.

### D7 — Visibility rules for guests
- **What:** a track is guest-visible only if all of these hold:
  - it has an artist and a title (not `UNKNOWN`);
  - it is playable (`canPlayType` on the TV browser returned `probably`/`maybe` for its MIME type; this is evaluated in the browser and sent with the catalogue);
  - it is not `MISSING`;
  - it is not a duplicate. Duplicates share an AcoustID recording ID or the same `content_hash`; the first one (best format: lossless before lossy) is the "primary", the others point to it.
- Invisible tracks appear in the host's correction list with the reason ("Unbekannt", "In diesem Browser nicht abspielbar", "Datei fehlt", "Doppelt").

### D8 — Limits
- **What:** all subfolders are scanned. Audio files are detected by extension and MIME type.
  - Above 5000 audio files the first 5000 (sorted by path) are taken, and the host sees "Nur die ersten 5000 Songs werden verwendet."
  - Non-audio files are ignored silently.

### D9 — Host correction is party-scoped
- **What:** `PATCH /api/party/{id}/local/tracks/{trackId}` (host PIN required) sets artist, title and album and marks the source `HOST`.
  - The correction never writes to `track_recognition_cache`.
  - A later fingerprint result does not overwrite a `HOST` entry.
  - The same list UI is shown on the TV laptop (setup page and a "Songs bearbeiten" entry) and on the host's phone under "Songs bearbeiten" in the host menu (`/songs`).

### D10 — Covers
- **Embedded cover:** the browser scales it to 200 × 200 px JPEG (~15 kB), uploads it with the track and stores it as `bytea`, served at `/api/party/{id}/local/tracks/{trackId}/cover`. It is deleted with the party.
- **Otherwise:** if a release group is known, `https://coverartarchive.org/release-group/{mbid}/front-250` is stored as the image URL. Clients load it directly; failures fall back to the existing placeholder (`web-ui` "Cover Images Have a Working Fallback").
- **Otherwise:** no image, so the placeholder is shown.
- **Rejected:** uploading full-size covers (size, no benefit).

### D11 — Playback control over SSE
- **What:** new party-scoped SSE events to the TV:
  - `local-play {trackId, positionMs}`, `local-pause`, `local-resume {positionMs}`;
  - plus the existing `track-changed`.
- The advance commits when the backend sends `local-play` (as with Spotify's 2xx). After a reload the TV calls `POST .../local/player/ready` and gets the current song and position back. On the `ended` event it calls the existing `POST .../track/next`.
- Errors (decoding failure, missing file) → `POST .../local/playback/failed` → the backend marks the track and advances.
- **Rejected:** letting the TV decide what plays next (would split the source of truth; the DB stays authoritative).

### D12 — Autoplay unlock without a TV click in the normal case
- **What:** browsers allow sound only in a tab the user has interacted with. The local setup runs in the same tab as the player (D15), so when the player opens, the TV tests this by playing a short silent sound with sound on.
  - **Allowed:** the TV reports itself ready (`POST .../local/player/ready`), and the host starts the music with Play in the dashboard (Miriam's decision, 2026-11-30).
  - **Blocked, or after a reload:** a single button is shown ("Party starten", or "Zugriff erlauben" / "Musikordner erneut wählen", which reattach the folder at the same time).
- Until the TV is ready, the backend treats the device as not ready, so the existing "Play Controls Locked Without Active Playback Device" behaviour applies. The `device-updated` event unlocks the dashboard controls.
- The end of the silent sound must not count as a song end.

### D13 — Refill and empty queue
- **What:** `LocalMusicProvider.refillQueue` picks a random guest-visible track that is not in the queue and has not played in this party.
  - Played tracks are tracked per party in memory/DB without building a visible history.
  - When everything has played, the played set resets.
  - "Warteschlange ist leer" only when the folder has no visible tracks.

### D14 — Blocklist for local parties
- **What:**
  - Word entries work unchanged on artist and title.
  - Artist entries store the normalised artist name (lower case, accents stripped, "feat." parts split) instead of a Spotify ID.
  - Song entries store the URI `local:<trackId>`.
  - The artist search on the blocklist page reads the party's catalogue.
- `BlocklistKind` stays the same; only the stored value differs by provider.

### D15 — Setup flow (variant 1) and iOS
- **Web:** "Party erstellen" with "Lokaler Ordner" → new page `select-folder` ("Musikordner wählen", scan progress, correction list, "Weiter") → `select-blocklist` → `party-ready`. No Spotify login, no playlist step.
- **iOS:** the option is shown disabled with "Nur am Computer möglich".
- The setup page must run on the TV laptop. `party-ready` keeps explaining the separate TV device; for local parties the text says the TV laptop is the one holding the folder.

### D16 — Chromaprint spike first, plan B in the backend
- **What:** before building D5 step 2, verify a Chromaprint WASM build in Chrome, Edge, Firefox and Safari with the generated test files.
- **Plan B:** the browser sends the first 120 s as 11 kHz mono 16-bit PCM (~2.6 MB per song) to the backend, which runs `fpcalc` (Chromaprint CLI) in the container. This costs upload bandwidth but no other design decision changes.

### Schema changes (`setup.sql` and `deployment/k8s/01-postgres.yaml`)
```
party.provider_kind            accepts 'LOCAL' (VARCHAR, no enum change needed)

local_track (
  id UUID PK, party_id VARCHAR FK→party ON DELETE CASCADE,
  file_key VARCHAR NOT NULL, content_hash VARCHAR, mime_type VARCHAR, duration_ms INTEGER,
  artist VARCHAR, title VARCHAR, album VARCHAR,
  source VARCHAR NOT NULL,          -- TAG | FILENAME | FINGERPRINT | HOST | UNKNOWN
  status VARCHAR NOT NULL,          -- OK | UNKNOWN | UNPLAYABLE | MISSING | DUPLICATE | FAILED
  playable BOOLEAN,                 -- canPlayType result of the TV browser
  duplicate_of UUID, mb_recording_id VARCHAR, mb_release_group_id VARCHAR,
  cover_thumb BYTEA, has_cover BOOLEAN, cover_url TEXT,
  fingerprint_state VARCHAR,        -- PENDING | DONE | NO_MATCH | SKIPPED
  played BOOLEAN, created_at TIMESTAMPTZ,
  UNIQUE (party_id, file_key))

track_recognition_cache (
  content_hash VARCHAR PK, artist VARCHAR, title VARCHAR, album VARCHAR,
  mb_recording_id VARCHAR, mb_release_group_id VARCHAR, matched BOOLEAN, created_at TIMESTAMPTZ)
```
- `has_cover` exists so search and queue never load the lazy `cover_thumb` bytes.
- `matched = false` caches "AcoustID knows no match" as well, so the same file is not asked again.
- Existing data needs no migration: new tables only.
- The k8s Postgres has no volume and is re-initialised from the ConfigMap on deploy, so the ConfigMap must be updated together with `setup.sql`. The cache is therefore lost on each deploy in the current cluster setup, which is acceptable.
- `local_track` rows are removed with their party (existing one-month deletion via cascade).

### Implementation notes (added during apply)
- **Queue code shared:** the provider-independent queue, like and progress SQL moved from `SpotifyMusicProvider` into `service/QueueQueries`, which both providers use (D1).
- **Search matching in Java:** it ignores case and accents ("arzte" finds "Die Ärzte"), so it does not depend on the DB collation.
- **Chromaprint without top-level await:** `services/chromaprint.ts` loads the emscripten factory of `@unimusic/chromaprint` directly, because the package entry uses top-level await, which the Karma build rejects. Decoding uses an `OfflineAudioContext`. `chromaprint.wasm` is copied to the build root via `angular.json` assets.
- **Player stays in the setup tab:** for local parties `party-ready` opens the player in the same tab, so the chosen folder stays in memory and no reattach is needed. A new window would lose the `File` objects.
- **Start click:** the silent unlock sound must not count as a song end (found in the live test).
- **AcoustID request (live check):** `meta=compress` returns only recording ids, and requesting `releasegroups` drops title and artists for recordings without a known release. So the client asks with `recordings releasegroups` first and, if the names are missing, once more with `recordings` only. An answer with `status != ok` is an error, not "no match": it keeps the track pending and is never cached.

## Risks / Trade-offs

- **Chromaprint in WebAssembly does not work in one browser** → spike first (D16), plan B with `fpcalc` in the backend.
- **AcoustID rate limit (3/s) makes the first scan of a large folder take 10–20 min** → tags first so search works at once; background queue; global cache by checksum.
- **AcoustID is unreachable or the key is missing** → fall back to tags and file name; hint for the host; nothing blocks the party.
- **Firefox/Safari forget the folder on reload** → re-attach by `file_key` without rescan (D6); one combined click with the autoplay unlock (D12).
- **Fingerprinting slows playback on a weak TV laptop** → limited parallelism, pause fingerprinting while a seek or track start is happening.
- **Wrong AcoustID match** (live vs. studio, compilation) → pick by duration and album tag; the host can correct it (D9).
- **Big catalogue upload** (5000 rows plus thumbnails) → batches of 200, thumbnails ≤ 15 kB, deduplicated by `content_hash`.
- **Cover Art Archive links break or load slowly** → the existing image fallback.
- **The cache is reset on each cluster deploy** (no PVC) → acceptable; recognition just runs again.

## Migration Plan

1. Deploy the backend with the new tables (ConfigMap and `setup.sql`). Spotify parties are unaffected.
2. Deploy the frontend with "Lokaler Ordner" enabled.
3. Miriam adds the `ACOUSTID_API_KEY` secret. Until then, local parties work with tags and file names only.
4. **Rollback:** disable the option in "Party erstellen". The tables can stay.

## Open Questions

- Which Chromaprint WASM package works in all four browsers with Angular 22? Answered by the spike (D16).

### Spike results (2026-11-30, Chromium 153 in the devbox)
Test files: 30 s synthetic melodies generated by `ai/scratch/local-folder-spike/gen.mjs` (MP3 with ID3 tags and cover, MP3 without tags, "Künstler - Titel" MP3, WAV with the same melody as an MP3, a corrupt file). FLAC and M4A could not be generated without a native encoder and are left to the manual browser test.

| Library | Kind | Time per 30 s file | Notes |
|---|---|---|---|
| `music-metadata` 13 | tag reader | < 20 ms | artist/title/album/cover read correctly; untagged files give empty fields; the corrupt file fails cleanly |
| `@unimusic/chromaprint` 0.1.4 | original C Chromaprint compiled to WASM (fpcalc logic) | 270–550 ms incl. its own decoding | reference implementation; plain ESM with `new URL('chromaprint.wasm', import.meta.url)`; corrupt file → "Unable to decode audio data" |
| `rusty-chromaprint-wasm` 0.1.5 | Rust port, "test2/fpcalc compatible" | ~230 ms decode + ~100 ms | uses the ESM-WASM import form that esbuild/Angular cannot bundle; had to be instantiated by hand |
| `chromaprint-web` 1.0.2 | other Rust port | ~230 ms decode + ~130 ms | output differs more from the reference than rusty |

- The compressed fingerprints of the three libraries are not byte-identical (different resampling/decoding), but share the header. AcoustID lookups match fuzzily, so this is expected.
- Robustness: the raw fingerprint of the same melody as MP3 vs. WAV is 96.8 % bit-identical; a different melody only 54 % (random level). Duplicate detection via AcoustID or similarity works.
- `canPlayType`: MP3 "probably", WAV "maybe" in Chromium. Both must count as playable (D7).
- Speed: about 0.5 s per 30 s in Chromium, so roughly 1–2 s per song for the first 120 s. A 5000-song folder takes over an hour of background fingerprinting. Tags and names make search usable at once (D5), so this is acceptable, but the progress display must show it.
- Firefox and WebKit cannot run in the devbox (missing NSS/GTK system libraries). They are tested by hand with the same test page (`run.mjs serve`, port 4310).
- **Decision:** plan A with `@unimusic/chromaprint`, because it is the original algorithm AcoustID uses. A real lookup with the AcoustID key is still to be confirmed (task 8.2).
- The exact AcoustID application name and contact for the User-Agent. Miriam decides when registering.
