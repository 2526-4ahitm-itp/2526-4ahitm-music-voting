# Proposal: Fix early auto-refill at the start of a local party

## Why

Found in a manual test on 2026-12-13: in a local folder party, when a guest adds the very first song, a second song from the folder is auto-filled within a fraction of a second, so guests see two songs although they added one. From the second song on, the refill correctly happens only shortly before a song ends. The cause is a stale song length in the TV player: before the first song it plays a ~50 ms silent sound to check whether sound is allowed, keeps that length, and so thinks the new song is about to end.

## What Changes

- The TV player of a local party forgets the length and position of the previous sound when it switches to a new song, so the "about 3 seconds before the end" preload is not triggered at the start of a song.
- The playback spec states explicitly when auto-refill happens: shortly before the playing song ends (preload) or on a track advance, but never right after a song starts. This replaces the ambiguous sentence "Refill MUST be evaluated server-side after a track advance or after a song starts."

No API, SSE event or DB schema changes.

## Capabilities

### New Capabilities
_None._

### Modified Capabilities
- `playback`: requirement "Empty Queue Behavior" — clarifies the timing of the refill and adds a scenario for the first song of a party.

## Impact

- **Frontend:** local TV player service (`local-player.ts`) and its test.
- **Backend:** not affected.
- **iOS:** not affected.
- **DB schema:** not affected.
- **Hugo docs, slides, README files:** not affected.
