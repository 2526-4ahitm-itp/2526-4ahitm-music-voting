# Search Specification

## Purpose

Defines how guests find songs to add: free-text search through the party's provider, with a top-charts fallback when the search box is empty. Search results are the only way to add a song to the queue.

## Requirements

### Requirement: Search Uses the Party's Provider
Search queries MUST be sent to the provider the party is bound to. Cross-provider search MUST NOT occur. A party bound to a local folder MUST search only the guest-visible songs of its own folder catalogue, matching the query against artist, title and album case-insensitively.

#### Scenario: Spotify party searches Spotify
- GIVEN a party bound to Spotify
- WHEN a guest submits the search query "Imagine"
- THEN results come from Spotify
- AND no results come from YouTube

#### Scenario: YouTube party searches YouTube
- GIVEN a party bound to YouTube
- WHEN a guest submits a search query
- THEN results come from YouTube
- AND no results come from Spotify

#### Scenario: Local party searches only its folder
- GIVEN a party bound to a local folder that contains "Queen – Bohemian Rhapsody"
- WHEN a guest submits the search query "queen"
- THEN the result contains "Queen – Bohemian Rhapsody"
- AND no result comes from Spotify or from another party's folder

#### Scenario: Hidden folder songs are never found
- GIVEN a local party with a song marked "Unbekannt"
- WHEN a guest searches for its file name
- THEN the song is not in the results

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

### Requirement: Add From Search Result Only
The "+" affordance on a search result MUST be the only supported way for a guest to add a song to the queue. Pasting a URL or ID MUST NOT be a supported add path.

#### Scenario: Guest has no way to paste a link
- GIVEN a guest is on the add-song view
- WHEN the guest inspects the UI
- THEN there is no input accepting URLs or song IDs
- AND adds are possible only by tapping "+" on a search result

### Requirement: iOS Search Handles Unavailable Tracks and Backend Errors Gracefully
The iOS search client MUST silently skip null or unavailable track entries returned by Spotify without failing the entire result set. The client MUST distinguish between a successful response with no matching results, a backend-side error (non-2xx HTTP status), and a network failure, and display an appropriate message for each case.

- Null entries in the Spotify `items` array MUST be filtered out; a response that is otherwise valid MUST still show the non-null results.
- A non-2xx HTTP response MUST show a specific "Suche fehlgeschlagen" message and MUST NOT show "Backend nicht erreichbar".
- A network-level failure (no connection, timeout) MUST show "Backend nicht erreichbar. Bitte Backend starten und erneut versuchen."

#### Scenario: Response contains some null tracks
- GIVEN the Spotify search API returns an `items` array where two out of five entries are null (e.g. tracks unavailable in the current market)
- WHEN the iOS search client receives the response
- THEN the three valid tracks are displayed
- AND no error message is shown
- AND the app does not crash or show an empty list

#### Scenario: Backend returns a non-2xx error
- GIVEN the backend returns HTTP 500 for a search query
- WHEN the iOS search client receives the response
- THEN "Suche fehlgeschlagen. Bitte erneut versuchen." is shown
- AND "Backend nicht erreichbar" is NOT shown

#### Scenario: No network connection
- GIVEN the device has no network connectivity
- WHEN the iOS search client attempts a search
- THEN "Backend nicht erreichbar. Bitte Backend starten und erneut versuchen." is shown

### Requirement: Queued Songs Show a Disabled Checkmark in Search Results
A search result whose track URI is already present in the party's queue MUST display a checkmark in place of the "+" affordance and MUST be unclickable. This state MUST be visible to every client viewing search results, not only the guest who added the song, and MUST update live without a manual refresh as the queue changes. Exception: the web guest page shows such a result as a like control instead of a checkmark (see `guest/spec.md` "Guest Votes on Queued Songs from Search Results"); it still cannot be added again.

#### Scenario: Song added by one guest shows as queued for another guest
- GIVEN guest A and guest B both have the same search results open in the iOS app
- WHEN guest A adds song X to the queue
- THEN guest B's search result for song X switches from "+" to a disabled checkmark without guest B refreshing
- AND guest A's own result for song X also shows a disabled checkmark

#### Scenario: Already-queued song shown on initial search
- GIVEN song X is already in the party's queue
- WHEN the host searches on the web dashboard and song X appears in the results
- THEN song X's result shows a disabled checkmark from the moment results are displayed

#### Scenario: Song removed from queue reverts to addable
- GIVEN song X is in the queue and its search result shows a disabled checkmark
- WHEN song X is removed from the queue (played to completion or removed by the host)
- THEN song X's search result, if still on screen, switches back to an enabled "+" without a manual refresh

#### Scenario: Web guest sees a like control instead of a checkmark
- GIVEN song X is in the queue
- WHEN a guest searches on the web guest page and song X appears in the results
- THEN song X shows its like count and heart instead of "+" or a checkmark
- AND no "+" for song X is offered

### Requirement: Blocklisted Search Results Cannot Be Added
Search results MUST indicate whether each track matches the party's blocklist. In the web host search, a blocked result MUST still be shown but greyed out, with a disabled "+" and the hint "Nicht erlaubt.". In the web guest search, a song by a banned artist MUST NOT be shown at all; a song blocked only by a word or song entry MUST be shown greyed out with a disabled "+" and no text next to it. When the guest search removed songs or shows greyed-out songs, a hint MUST appear below the search field: "Dieser Artist ist vom Gastgeber gesperrt." if songs were removed and the search term is the name of a banned artist (case-insensitive, surrounding spaces ignored), otherwise "Einige Ergebnisse sind vom Gastgeber gesperrt.". The hint MUST NOT say which result is affected or why. If every result was removed, this hint MUST replace "Keine Treffer für „…“". The result MUST NOT list or reveal any blocklist entry other than the artist the guest searched for by name.

#### Scenario: Guest sees a blocked song in search
- GIVEN the blocklist contains the word "live"
- WHEN a guest searches and "Song X (Live)" appears in the results
- THEN "Song X (Live)" is shown greyed out with a disabled "+"
- AND no hint text such as "Nicht erlaubt." is shown next to it
- AND "Einige Ergebnisse sind vom Gastgeber gesperrt." is shown below the search field
- AND other results remain addable

#### Scenario: Host sees a blocked song in search
- GIVEN the blocklist contains the word "live"
- WHEN the host searches and "Song X (Live)" appears in the results
- THEN "Song X (Live)" is shown greyed out with a disabled "+"
- AND the hint "Nicht erlaubt." is shown

#### Scenario: Host still sees songs of a banned artist
- GIVEN the blocklist contains artist A
- WHEN the host searches for "A"
- THEN the songs of artist A are shown greyed out with "Nicht erlaubt."

#### Scenario: Guest searches for a banned artist by name
- GIVEN the blocklist contains artist "Drake"
- WHEN a guest searches for "drake"
- THEN no song by Drake is shown
- AND "Dieser Artist ist vom Gastgeber gesperrt." is shown below the search field
- AND songs by other artists in the results remain shown

#### Scenario: Banned artist's songs are hidden from an unrelated search
- GIVEN the blocklist contains artist A
- WHEN a guest searches for a term that is not A's name and a song by artist A is among the results
- THEN that song is not shown
- AND "Einige Ergebnisse sind vom Gastgeber gesperrt." is shown below the search field
- AND artist A's name is not shown anywhere

#### Scenario: All results hidden
- GIVEN the blocklist contains artist "Drake"
- WHEN a guest searches for "Drake" and every result is a song by Drake
- THEN "Dieser Artist ist vom Gastgeber gesperrt." is shown
- AND "Keine Treffer für „Drake“" is not shown

#### Scenario: No hint when nothing was hidden or greyed out
- GIVEN the blocklist contains artist A
- WHEN a guest searches and no result is by artist A or otherwise blocked
- THEN no hint about blocked results is shown

#### Scenario: Blocked result does not reveal the reason
- GIVEN the blocklist contains the word "live"
- WHEN a guest searches and a song blocked by that word appears in the results
- THEN the result is marked as not allowed
- AND neither the word nor any other blocklist entry is shown to the guest

#### Scenario: Song blocked by the host is greyed out on the next search
- GIVEN the host blocked song X via "Song entfernen" → "Entfernen und sperren"
- WHEN a guest searches and song X appears in the results
- THEN song X is shown greyed out with a disabled "+"
- AND "Einige Ergebnisse sind vom Gastgeber gesperrt." is shown below the search field

#### Scenario: Open search results update as soon as the host blocks a song
- GIVEN a guest has search results open in the web app and song X is shown addable
- WHEN the host blocks song X via "Song entfernen" → "Entfernen und sperren"
- THEN the guest's results update without the guest searching again
- AND song X is shown greyed out with a disabled "+"
- AND the update does not tell the guest which entry was added

#### Scenario: Open search results update when the host bans an artist
- GIVEN a guest has search results open in the web app that include a song by artist A
- WHEN the host adds artist A to the blocklist
- THEN the guest's results update without the guest searching again
- AND the song by artist A is no longer shown

### Requirement: iOS Search Applies the Party Blocklist Like the Web
The iOS search MUST treat blocklisted results like the web search of the same role. For guests it MUST request guest results, so songs by banned artists are not shown, and show the same hint below the search field. Blocked results MUST be greyed out with a disabled "+"; guests MUST NOT see a reason (accessibility label "Nicht verfügbar"), the host sees "Nicht erlaubt.". An open search MUST refresh when the host changes the blocklist.

#### Scenario: iOS guest sees a blocked song greyed out
- **GIVEN** the blocklist contains the word "live"
- **WHEN** a guest searches in the iOS app and "Song X (Live)" is a result
- **THEN** "Song X (Live)" is shown greyed out with a disabled "+" and no reason next to it
- **AND** "Einige Ergebnisse sind auf dieser Party nicht zulässig." is shown below the search field

#### Scenario: iOS guest searches for a banned artist
- **GIVEN** artist A is on the blocklist
- **WHEN** a guest searches for "A" in the iOS app
- **THEN** no song by artist A is listed
- **AND** "Dieser Artist ist nicht zulässig." is shown instead of "Keine Ergebnisse gefunden." if nothing else remains

#### Scenario: iOS host sees why a song is blocked
- **GIVEN** the blocklist contains the word "live"
- **WHEN** the host searches in the iOS app and "Song X (Live)" is a result
- **THEN** it is shown greyed out with a disabled "+" and the text "Nicht erlaubt."

#### Scenario: Blocklist change refreshes an open iOS search
- **GIVEN** a guest has search results open in the iOS app
- **WHEN** the host adds or removes a blocklist entry
- **THEN** the iOS search runs again and shows the updated greyed-out results and hint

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
