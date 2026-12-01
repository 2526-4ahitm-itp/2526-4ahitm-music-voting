## MODIFIED Requirements

### Requirement: Empty Search Shows Top Charts
An empty dedicated search view (iOS) MUST show the top 10 tracks of the party's provider; the feed MUST NOT be region-locked. A local folder party has no top charts and MUST show 10 random guest-visible folder songs instead. On the web guest page the field sits above the queue, so an empty field without focus MUST show the queue (see `guest/spec.md` "Guest Uses One Page for Queue and Search"; focus: "Focused Empty Search Field Shows Suggestions").

#### Scenario: Guest opens search with empty input
- GIVEN a guest opens a dedicated search view (iOS) with an empty input
- WHEN results are requested
- THEN the 10 top-chart tracks of the party's provider are shown
- AND the result set is the same regardless of the guest's country

#### Scenario: Empty search in a local party
- GIVEN an iOS guest in a local folder party opens the search view with an empty input
- WHEN results are requested
- THEN 10 random guest-visible songs from the folder are shown

#### Scenario: Empty field on the web guest page
- GIVEN a guest is on the web guest page `/voting`
- WHEN the search field is empty and does not have the focus
- THEN the queue is shown and no Top-Charts or suggestions request is sent

## ADDED Requirements

### Requirement: Focused Empty Search Field Shows Suggestions
On the web guest page `/voting` and on the web host dashboard, focusing the empty search field MUST show up to 10 suggested songs under the label "Vorschläge" in place of the queue list, loaded from `GET /api/party/{id}/track/suggestions` (guest page with `audience=guest`, same response shape as the track search). Suggestions MUST be added with "+" like search results. As soon as the field holds text, the search results replace the suggestions.

#### Scenario: Typing replaces the suggestions
- GIVEN a guest sees the suggestions
- WHEN the guest types "abba"
- THEN the search results for "abba" are shown instead of the suggestions

#### Scenario: Adding a suggestion
- GIVEN a guest sees the suggestions
- WHEN the guest taps "+" on a suggested song
- THEN the song is added to the queue as a guest add, like from a search result

### Requirement: Suggestions Can Be Closed
While suggestions are shown, a button with the `aria-label` "Vorschläge schließen" MUST be shown in place of the clear button. Activating it or pressing Escape MUST show the queue again. If no song can be suggested, the text "Keine Vorschläge – such einfach nach einem Song." MUST be shown. If the request fails, the queue MUST be shown again without an error toast.

#### Scenario: Closing the suggestions
- GIVEN a guest sees the suggestions
- WHEN the guest taps "Vorschläge schließen"
- THEN the queue list with ranks and likes is shown again

#### Scenario: Nothing to suggest
- GIVEN a local folder party in which every visible song is already queued
- WHEN a guest taps into the empty search field
- THEN "Keine Vorschläge – such einfach nach einem Song." is shown

#### Scenario: Request fails
- GIVEN the suggestions request fails
- WHEN a guest taps into the empty search field
- THEN the queue is shown and no error toast appears

### Requirement: Suggestion Sources per Provider
A local folder party MUST suggest random guest-visible songs from its own folder. A Spotify party MUST suggest songs from the queue auto-refill sources in this order: the party's default playlist, top tracks of the artists guests added in this party, the Top-Charts playlist, then the search fallbacks (see `playback/spec.md` "Empty Queue Behavior"). The Spotify Recommendations API MUST NOT be required.

#### Scenario: Local party suggests folder songs
- GIVEN a local folder party whose folder holds 15 guest-visible songs, 2 of them in the queue
- WHEN a guest taps into the empty search field on `/voting`
- THEN up to 10 songs from the folder are shown under "Vorschläge"
- AND none of them is one of the 2 queued songs
- AND no song marked "Unbekannt", "Doppelt", "Datei fehlt" or "In diesem Browser nicht abspielbar" is shown

#### Scenario: Spotify party suggests from the default playlist
- GIVEN a Spotify party with a default playlist
- WHEN the host taps into the empty search field on the dashboard
- THEN up to 10 songs from the default playlist are shown under "Vorschläge"

#### Scenario: Spotify party without default playlist
- GIVEN a Spotify party without a default playlist in which guests added songs by "Daft Punk"
- WHEN a guest taps into the empty search field
- THEN the suggestions include top tracks of "Daft Punk" or, if that yields nothing, songs from the Top-Charts playlist

### Requirement: Suggestions Respect Queue and Blocklist
Songs already waiting in the queue or playing MUST NOT be suggested. The party blocklist MUST apply exactly as for search results ("Blocklisted Search Results Cannot Be Added"): guests never see songs by a banned artist, and other blocked songs are shown greyed out with "Nicht erlaubt.".

#### Scenario: Banned artist is not suggested to guests
- GIVEN the blocklist bans the artist "Helene Fischer" and a source contains one of her songs
- WHEN a guest opens the suggestions
- THEN that song is not shown

#### Scenario: Queued song is not suggested
- GIVEN song X is waiting in the queue
- WHEN the host opens the suggestions
- THEN song X is not among them
