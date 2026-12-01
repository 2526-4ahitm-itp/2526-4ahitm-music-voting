## Why

Today every party needs a Spotify Premium account. Many hosts have their music as files on a laptop instead (MP3, WAV, …), often with missing or messy names. A "local folder" party lets them use that collection: guests search and like exactly the songs in the folder, and playback, queue, pause and skip work as before. It also removes the Premium hurdle. Decisions come from the explore session of 2026-11-30.

## What Changes

- New provider kind **`local`** ("Lokaler Ordner"). It is chosen when the party is created and fixed for the party's lifetime, like Spotify. A party is either Spotify or a local folder, never both.
- **Setup on the laptop (variant 1):** create party → choose music folder → blocklist → go live. Spotify login and the playlist picker are skipped for local parties.
- **Folder access in every desktop browser (variant C):** read-only access only. Chrome and Edge remember the folder (`showDirectoryPicker`), so after a reload one click on "Zugriff erlauben" is enough. Firefox and Safari use `<input webkitdirectory>`, and the host picks the folder again after a reload. In both cases files are matched again by path and size without a new scan, and the party keeps running.
- **Files are never renamed, moved or changed.** "This file is this song" is stored only as a mapping in the database. The audio itself never leaves the laptop.
- **Recognition in the background:**
  - embedded tags and file/folder names are read at once, so guests can search within seconds;
  - then an AcoustID audio fingerprint runs for **every** file and confirms or corrects the result, which also identifies files without any name;
  - the backend holds the AcoustID key and the shared rate limit.
- **Visibility:**
  - files that stay unrecognised, or that the TV browser cannot play (checked with `canPlayType`), are invisible to guests and listed for the host;
  - duplicates (same fingerprint) show once;
  - all subfolders are scanned, up to 5000 audio files; beyond that the host sees a hint.
- **Host correction** of artist, title and album on the host phone and on the TV laptop. Corrections apply to this party only.
- **Covers:** the embedded cover is uploaded as a small thumbnail. Without one, the Cover Art Archive cover of a recognised song is used. Otherwise the placeholder is shown.
- **Recognition cache across parties:** file checksum → artist, title, album. It holds no paths and no party, so the same files are recognised at once next time.
- **Playback:**
  - the TV player plays the file through an `<audio>` element, controlled by the backend over SSE;
  - song end, skip, pause, resume, likes, queue order and the "Warteschlange ist leer" behaviour work as before;
  - the queue is refilled with not-yet-played songs from the folder;
  - the host starts the music with Play in the dashboard. A click on the TV is needed only if the browser blocks sound or after a reload ("Party starten" / reattach the folder).
- **Blocklist** in local parties: words as before. Artists are matched by normalised artist name, songs by their local track ID.
- **iOS app:** guests use local parties normally. When creating a party, "Lokaler Ordner" is shown disabled with "Nur am Computer möglich".
- Not in this change: AI clean-up of messy names. It follows as a separate change (`add-ai-track-cleanup`).

## Capabilities

### New Capabilities
- `local-library`: local folder as music source. Covers:
  - folder selection and re-attachment;
  - read-only access;
  - recognition (tags, file name, fingerprint) and the recognition cache;
  - the party catalogue, guest visibility, duplicates and limits;
  - host correction and covers;
  - playback from the TV, refill from the folder, the blocklist for local tracks, and iOS behaviour.

### Modified Capabilities
- `party`: party creation accepts the provider `local`.
- `host`: the provider choice offers "Lokaler Ordner" as selectable. The setup flow for local parties skips Spotify login and playlist.
- `search`: local parties search only their own folder catalogue. An empty dedicated search view shows songs from the folder instead of top charts.

## Impact

- **Backend:**
  - `ProviderKind.LOCAL`, a new `LocalMusicProvider` behind `MusicProvider`/`MusicProviderFactory`;
  - catalogue upload and correction endpoints, AcoustID and MusicBrainz / Cover Art Archive clients with a rate-limited queue;
  - new SSE commands for the TV player (play, pause, resume a local track).
- **DB schema (`setup.sql` and the k8s ConfigMap):**
  - new tables `local_track` (per party, deleted with the party) and `track_recognition_cache` (global);
  - cover thumbnails stored small or as a URL.
- **Frontend:**
  - "Party erstellen" (new option);
  - new setup page "Musikordner wählen" with scan progress and correction list;
  - TV player (`/startpage`) with a local audio path, re-attach prompt and start click;
  - host dashboard: correction list and blocking local songs;
  - guest search unchanged in look.
- **New frontend dependencies:** a tag reader (e.g. `music-metadata`) and a Chromaprint WebAssembly build. Both must be checked in a spike first; if Chromaprint fails, plan B computes the fingerprint in the backend.
- **iOS:** party creation shows the disabled option. Guest views are unchanged.
- **Deployment / ops:** Miriam registers an AcoustID application and adds the key as a Kubernetes secret (env var, e.g. `ACOUSTID_API_KEY`). Without a key, recognition falls back to tags and file names.
- **Tests:** small generated, licence-free audio files in the test resources. No real songs in the repository.
- **TV page design:** visible changes on `/startpage` are shown as screenshots before they are committed.
