# Design: Fingerprint only unknown songs, with an expiring cache

## D1 Which songs are looked up
`upsert` sets `fingerprint_state` to `SKIPPED` for songs named by tags or file name. The TV only fingerprints `PENDING` songs, so the frontend scan needs no change. A song that is still unknown and was skipped for a missing key becomes `PENDING` again on the next scan. A host correction also ends a pending lookup.

## D2 Expiring cache
Results are stored by `content_hash` for all parties and used for songs that are `PENDING`; named songs never read the cache. An entry is used if its `matcher_version` is the current one and it is younger than 90 days (match) or 30 days (no match). Otherwise the song is looked up again and the entry is overwritten. `MATCHER_VERSION` must be increased when D3 or D4 change. An existing database needs the new column: drop and recreate the table, it only holds repeatable lookups.

## D3 Choice of the recording
1. Ask with `recordings releasegroups sources`. If a recording has no title or artist, ask again with `recordings sources` and fill in the names by recording id.
2. Go through the results by score. Drop recordings whose known duration differs by more than 30 s; use the first result with a recording left.
3. Order: duration within 5 s, then within 30 s, then unknown duration; then most sources; then closest duration.

Nothing left means "no match": an unknown song is better than a wrong one.

## D4 Choice of the album and cover
Order of release groups: same title as the album tag, by the recording's artist, no secondary type (compilation, live, remix, …), album/single/EP before other types, then AcoustID's order. The first is the album. For the cover, the first three are checked at the Cover Art Archive (HEAD, no redirect followed); the first with a cover wins. If the archive is unreachable, the first one is used as before.

## D5 Duplicates
Files are duplicates if they share the MusicBrainz recording, the checksum, or normalised artist and title with durations at most 3 s apart. Without a known duration, names alone do not count, so a live version is not hidden by mistake.
