# Tasks: Fix early auto-refill at the start of a local party

## 1. Test first

- [x] 1.1 Add a test to `local-player.spec.ts`: after the silent probe left a short duration, `play()` of a new track yields a state with `durationMs` 0 and `positionMs` 0 (fails before the fix)
- [x] 1.2 Add a test: after `probeAudio()` (via `playerReady` path) the state holds no duration

## 2. Fix (D1, D2)

- [x] 2.1 In `LocalPlayerService.play()`, reset `positionMs` and `durationMs` to 0 together with the new `trackId`
- [x] 2.2 In `probeAudio()`, clear `positionMs`/`durationMs` after the probe
- [x] 2.3 Comment both places with the reason (stale length triggered `prepare-next`)

## 3. Verify

- [x] 3.1 Run `npx ng test --watch=false --browsers=ChromeHeadless` — all green
- [x] 3.2 Manual: new local party, guest adds the first song → only that song is in the queue; an auto-filled song appears about 3 s before it ends
- [x] 3.3 `openspec validate fix-early-local-refill`
- [x] 3.4 Commit (after asking): `fix(frontend): no instant auto-refill at the start of a local party`
