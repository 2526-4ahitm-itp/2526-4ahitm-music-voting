# Design: Fix early auto-refill at the start of a local party

## Context

See proposal.md (Why). Current code:

- `startpage.ts` (TV page) calls `maybePrepareNext()` on every player state. It posts `POST /track/prepare-next` once per track when `duration - position` is between 0 and 3000 ms. For local parties, `onLocalState()` takes `duration` from `LocalPlayerService.state().durationMs` and falls back to the queue's `duration_ms` only when it is 0.
- `local-player.ts`: `probeAudio()` plays `SILENT_WAV` (about 50 ms) to check whether the tab may play sound. Its `loadedmetadata`/`timeupdate` events run `sync()`, which stores `durationMs ≈ 50` in the state. `play()` then sets the new `trackId` with `state.update(s => ({ ...s, trackId }))`, which keeps the stale 50 ms. `sync()` keeps the old value while the new file's `duration` is still `NaN`.
- Result, reproduced on 2026-12-13: the first state with the new `trackId` has duration 50 and position 0, so `prepare-next` fires and the backend auto-fills a song within about 0.2 s of the guest's add. From the second song on, the stale value is the length of the previous song, so nothing fires early.

The DB schema (`setup.sql`) does not change.

## Goals / Non-Goals

**Goals:**
- No `prepare-next` at the start of any local song, including the first one after the start click.
- A regression test for exactly this sequence.

**Non-Goals:**
- No change to the backend refill logic or to the Spotify player path.
- No UI marker for auto-filled songs (separate topic).

## Decisions

- **D1 — Reset `positionMs` and `durationMs` to 0 when `play()` switches to another track.** Then `onLocalState()` falls back to the queue's `duration_ms` until the file's metadata is loaded, and `sync()` fills in the real length afterwards. This fixes the root cause (state of the previous sound carried over) for every song switch. *Rejected:* resetting the state only after `probeAudio()` (fixes the symptom for the first song only, while any other short sound would show the same bug); ignoring durations under 3 s in `maybePrepareNext()` (would also skip the preload for genuinely short tracks).
- **D2 — Clear the state after `probeAudio()` as well** (`durationMs: 0`, `positionMs: 0`, keeping `trackId: null`), so the probe never leaves a length behind, even before a song is played. Cheap, and it keeps the state honest.

## Risks / Trade-offs

- [The queue's `duration_ms` is missing for a track] → `currentDuration` is 0 and `maybePrepareNext()` returns early until `loadedmetadata` arrives, so no early preload; the backend's refill on advance is still the safety net.
- [Progress bar shows 0 for a moment at song start] → It is the correct value for a new song; previously it briefly showed the old position.

## Migration Plan

Frontend-only; deploy as usual. Rollback: revert the commit.
