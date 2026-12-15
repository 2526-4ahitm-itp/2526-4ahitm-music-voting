# Proposal: Fingerprint only unknown songs, with an expiring cache

## Why

A live test on 2026-12-15 with a local folder showed three problems:

- "Musik.mp3" (Adele – Hello, 367 s) was shown as "Where Are Ü Now". AcoustID omits title and artist of the right recording when album data is requested, so the app skipped it and took one that is two minutes shorter.
- Covers were wrong: the app takes the first album AcoustID lists, often a sampler.
- Every file is looked up, although most already have a name. The lookup then only replaces good data. The cache keeps wrong results forever.

## What Changes

- Only songs without artist or title after reading tags and names are fingerprinted.
- The recognition cache only holds results of unknown songs. Entries expire (match 90 days, no match 30 days) and carry a matcher version, so wrong results do not stay forever. Removing it was tried first; it stays so that later parties with the same folder are faster.
- The recording is chosen by complete names, matching duration and number of sources.
- The album is chosen in favour of the artist's own regular releases; a release without a cover is skipped for the cover.
- Named duplicates (MP3 and WAV) are found by artist, title and duration, because they no longer have a fingerprint match.
- "Die Erkennung läuft weiter, …" is only shown while recognition is really running.

## Impact

- Specs: `local-library`
- Backend: `AcoustIdClient`, new `CoverArtClient`, `LocalLibraryService`, `TrackRecognitionCache`
- Schema: `setup.sql`, `deployment/k8s/01-postgres.yaml`
- Frontend: `select-folder`
- Trade-off: wrong tags are no longer corrected automatically, and named songs without an embedded cover show the placeholder. The host can correct names.
