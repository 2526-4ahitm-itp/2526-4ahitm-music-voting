# Design: Opening the player also opens the dashboard

## Context

`pages/party-ready/party-ready.ts` → `openPlayer()`: for a local party it navigates this tab to `/startpage?partyId=…`; for Spotify it calls `window.open('/startpage?partyId=…', '_blank')`. The Spotify Web Playback SDK starts in `SpotifyWebPlayerService.initPlayer`, called by the startpage; it checks `window.location.pathname` for `/startpage`, which is also true after an in-app navigation, so Spotify works in the same tab too. The chosen folder lives in memory of the setup tab (`FolderAccessService`), and the tab already has a user interaction, so the player can play sound without an extra click (local-library "Music of a Local Party Starts from the Dashboard"). No DB schema change (`setup.sql` unchanged).

## Goals / Non-Goals

**Goals:** player and dashboard in separate tabs after one click, without choosing the folder again.

**Non-Goals:** changing the dashboard's own "Player öffnen" button (it still opens `/startpage` in a new tab; for a local party the folder is reattached there as specified).

## Decisions

### D1 — Player stays, dashboard moves out (every provider)
On click: first `window.open('/dashboard?partyId=…', '_blank')` (synchronously in the click handler, so pop-up blockers allow it), then navigate this tab to the player.
One flow for both providers (Miriam, 2026-12-01), so hosts learn it once.
*Rejected:* player in the new tab — it has no folder access, so Firefox/Safari would ask for the folder again and Chrome/Edge for "Zugriff erlauben"; the click in the new tab would also be needed to unlock sound. For Spotify a new player window would work, but the two providers would then behave differently.

### D2 — Blocked pop-up
If `window.open` returns null (pop-up blocked), the player still opens in this tab; the dashboard is reachable from the host menu as before. No extra message: the host can always open the dashboard on the phone.

## Risks / Trade-offs

- [Pop-up blocker] → D2; the open runs inside the click, which browsers normally allow.
- [New tab gets the focus, TV tab is in the background] → the host switches to the player tab for the TV; sound is already unlocked there.
