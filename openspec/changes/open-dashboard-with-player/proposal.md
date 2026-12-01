# Proposal: Opening the player also opens the dashboard

## Why

In a local folder party, "Player auf diesem Gerät öffnen" turns the setup tab into the player and nothing else opens; in a Spotify party the player opens in a new window and the setup tab stays on the go-live step. Miriam (2026-12-01, while testing): player and dashboard should open as separate tabs, and Spotify should work the same way as the local folder. A local player cannot simply move to a new tab: only the tab in which the folder was chosen can read the files without choosing the folder again (Firefox, Safari) or confirming access (Chrome, Edge).

## What Changes

- Go-live step, every provider: "Player auf diesem Gerät öffnen" shows the player in this tab **and** opens the host dashboard in a new tab. For Spotify this replaces opening the player in a new window.
- If the browser blocks the new tab, the player still opens.
- The dashboard's own "Player öffnen" button is unchanged (new tab).
- No API, SSE or DB change.

## Capabilities

### New Capabilities

_None._

### Modified Capabilities

- `host`: "Host Setup Ends with a Go-Live Step" (the button no longer opens a new player window) and new requirement "Opening the Player Also Opens the Dashboard".

## Impact

- **Frontend:** `pages/party-ready/party-ready.ts` (`openPlayer`), its spec.
- **Backend, iOS, DB schema:** not affected.
- **Docs:** Hugo `docs/anleitung.md` (local folder section and "Musik auf den Monitor/TV bringen"). README files are not affected.
- **Slides:** not affected.
