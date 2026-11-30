## MODIFIED Requirements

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
When the search input of a dedicated search view is empty, the system MUST show the top 10 tracks from the party's provider. The top-charts feed MUST NOT be region-locked. For a party bound to a local folder there are no top charts; an empty dedicated search view MUST show 10 random guest-visible songs from the folder instead. On the web guest page the search field sits above the queue, so an empty field MUST show the queue instead of Top Charts (see `guest/spec.md` "Guest Uses One Page for Queue and Search").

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
- WHEN the search field is empty
- THEN the queue is shown and no Top-Charts request is sent
