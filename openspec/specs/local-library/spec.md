# local-library Specification

## Purpose

TBD - created by archiving change add-local-folder-provider. Update Purpose after archive.

## Requirements

### Requirement: Host Chooses a Music Folder During Setup
For a party with the provider `local`, the web host setup MUST continue after party creation with the step "Musikordner wählen", without a provider login and without the playlist picker. Then it continues to the blocklist setup and the go-live step. The folder MUST be chosen on the device that later runs the TV player. The step MUST show the scan progress and MUST allow continuing as soon as at least one song is visible to guests.

#### Scenario: Local party setup skips Spotify
- GIVEN a host creates a party with "Lokaler Ordner"
- WHEN the party has been created
- THEN the host sees "Musikordner wählen"
- AND no Spotify login and no playlist picker are shown
- AND after the folder step the host continues to the blocklist setup

#### Scenario: Continue is possible while recognition still runs
- GIVEN the host has chosen a folder and the first songs are visible to guests
- WHEN fingerprint recognition is still running in the background
- THEN "Weiter" is enabled
- AND recognition continues after the host moves on

### Requirement: Folder Access Is Read-Only and Files Are Never Changed
The system MUST request read-only access to the chosen folder in every browser. It MUST NOT rename, move, delete or modify any file or folder. The recognised artist, title and album MUST be stored only as a mapping in the database. Audio data MUST NOT be uploaded to the backend.

#### Scenario: Recognised song keeps its file name
- GIVEN a file "track07.wav" that is recognised as "Queen – Bohemian Rhapsody"
- WHEN recognition has finished
- THEN the file on disk is still named "track07.wav" and unchanged
- AND the party catalogue maps "track07.wav" to artist "Queen" and title "Bohemian Rhapsody"

#### Scenario: No audio reaches the server
- GIVEN a local party with a scanned folder
- WHEN songs are recognised and played
- THEN the backend receives only metadata, fingerprints, checksums and small cover thumbnails
- AND it never receives the audio file content

### Requirement: Folder Selection Works in Every Desktop Browser
Choosing a music folder MUST work in current desktop versions of Chrome, Edge, Firefox and Safari. Browsers that support remembering folder access MUST remember the folder, so that after a reload one confirmation ("Zugriff erlauben") is enough. Other browsers MUST ask the host to choose the folder again after a reload ("Musikordner erneut wählen"). All subfolders MUST be included.

#### Scenario: Chrome remembers the folder
- GIVEN a local party running in Chrome on the TV laptop
- WHEN the TV page is reloaded
- THEN the host sees "Zugriff erlauben" and confirms once
- AND the folder is available again without choosing it

#### Scenario: Firefox asks for the folder again
- GIVEN a local party running in Firefox on the TV laptop
- WHEN the TV page is reloaded
- THEN the host sees "Musikordner erneut wählen"
- AND after choosing the same folder the songs are available again

### Requirement: Reattaching a Folder Does Not Rescan or Interrupt the Party
After a reload, the files of the chosen folder MUST be matched to the stored catalogue by relative path and size, without repeating recognition for matched files. The queue, likes and the current song MUST remain unchanged while the folder is reattached, and playback MUST resume at the current position. Files that are no longer present MUST be hidden from guests. New files MUST be recognised like on the first scan.

#### Scenario: Reload keeps the queue and recognition
- GIVEN a local party with 300 recognised songs and 5 queued songs
- WHEN the TV page is reloaded and the folder is reattached
- THEN all 300 songs are available without a new recognition run
- AND the queue still contains the same 5 songs with their likes

#### Scenario: Missing file disappears for guests
- GIVEN a recognised song whose file was deleted from the folder
- WHEN the folder is reattached
- THEN the song no longer appears in guest search results
- AND the host's song list marks it "Datei fehlt"

### Requirement: Songs Are Recognised Immediately from Tags and Names
Right after the folder is chosen, the system MUST read the embedded tags of every audio file (artist, title, album, duration, cover). For files without usable tags it MUST derive artist and title from the file and folder names (for example "Künstler - Titel" or "Künstler/Album/03 Titel"). These results MUST be searchable by guests within seconds, before fingerprint recognition has finished.

#### Scenario: Tagged files are searchable at once
- GIVEN a folder with MP3 files that have artist and title tags
- WHEN the host chooses the folder
- THEN guests can find these songs by artist or title within a few seconds

#### Scenario: Name pattern is used when tags are missing
- GIVEN a file "ABBA - Dancing Queen.mp3" without tags
- WHEN the folder is scanned
- THEN the song is listed as artist "ABBA" and title "Dancing Queen"

### Requirement: Recognition Results Are Cached Across Parties
The system MUST store every fingerprint result in a cache keyed by a checksum of the file content and MUST use it for unknown songs with the same checksum in any party, without a new AcoustID lookup. A match MUST be used for at most 90 days and a missing match for at most 30 days. Results of an older matching logic MUST NOT be used. The cache MUST NOT contain file paths, party IDs, host data or host corrections.

#### Scenario: Same folder is recognised instantly next time
- GIVEN a folder whose unknown songs were fingerprinted in an earlier party
- WHEN a host chooses the same files in a new party
- THEN the songs are recognised without new AcoustID lookups

#### Scenario: Old result is looked up again
- GIVEN a cached match that is older than 90 days
- WHEN a host chooses the file in a new party
- THEN the song is looked up again and the new result replaces the old one

#### Scenario: Host correction stays in the party
- GIVEN a host corrects a title in party A
- WHEN another party scans the same file
- THEN that party gets the automatic recognition result, not the correction from party A

### Requirement: Only Recognised and Playable Songs Are Visible to Guests
A song from the folder MUST appear in guest search, refill and the queue only if it has an artist and a title, if the browser running the TV player can play its format, if its file is present, and if it is not a duplicate. All other songs MUST be invisible to guests and MUST appear in the host's song list with the reason "Unbekannt", "In diesem Browser nicht abspielbar", "Datei fehlt" or "Doppelt".

#### Scenario: Unknown file is hidden
- GIVEN a file without tags, without a usable name and without an AcoustID match
- WHEN a guest searches the party
- THEN the file never appears in the results
- AND the host's song list shows it as "Unbekannt"

#### Scenario: Unplayable format is hidden
- GIVEN the TV browser cannot play the format of a file
- WHEN the folder is scanned
- THEN the file is invisible to guests
- AND the host sees "In diesem Browser nicht abspielbar"

### Requirement: Duplicate Songs Appear Once
Files that are the same recording (same fingerprint match, the same content checksum, or the same artist and title with durations at most 3 seconds apart) MUST appear to guests as one song. The system MUST play one of the files and mark the others "Doppelt" in the host's song list.

#### Scenario: MP3 and WAV of the same song
- GIVEN the folder contains "Dancing Queen.mp3" and "Dancing Queen.wav" of the same recording
- WHEN a guest searches "Dancing Queen"
- THEN exactly one result is shown

#### Scenario: Live version with the same title stays visible
- GIVEN two files with the same artist and title whose durations differ by 60 seconds
- WHEN a guest searches for the title
- THEN both songs are shown

### Requirement: Folder Size Is Limited to 5000 Songs
The system MUST scan all subfolders but MUST use at most 5000 audio files per party. If the folder contains more, the host MUST see "Nur die ersten 5000 Songs werden verwendet." Non-audio files MUST be ignored without a message.

#### Scenario: Large archive
- GIVEN a folder with 8000 audio files
- WHEN the host chooses it
- THEN 5000 files are used
- AND the host sees "Nur die ersten 5000 Songs werden verwendet."

### Requirement: Host Corrects Song Details for the Party
The host MUST be able to change artist, title and album of any song in the party catalogue, including songs marked "Unbekannt", on the TV laptop and on the host's phone (host menu "Songs bearbeiten"). A correction MUST require the host PIN, MUST apply only to this party, MUST make an "Unbekannt" song visible to guests once artist and title are set, and MUST NOT be overwritten by a later automatic recognition. Changes MUST reach guests live via the `local-catalog-updated` SSE event.

#### Scenario: Host names an unknown song
- GIVEN a song marked "Unbekannt"
- WHEN the host enters artist "Die Ärzte" and title "Schrei nach Liebe"
- THEN guests can find "Die Ärzte – Schrei nach Liebe"

#### Scenario: Correction survives later recognition
- GIVEN the host corrected a song while its fingerprint lookup was still pending
- WHEN the fingerprint result arrives
- THEN the host's values remain

#### Scenario: Correction without host PIN is rejected
- GIVEN a request to correct a song without the host PIN
- WHEN it reaches the backend
- THEN it is rejected with 401

### Requirement: Local Songs Show a Cover When Available
If an audio file contains an embedded cover, the system MUST show a small version of it (at most 200 × 200 pixels). Otherwise, if the song was recognised by fingerprint and the Cover Art Archive has a cover for its album or another fitting release of the song, that cover MUST be shown. Otherwise the existing placeholder MUST be shown. Without an embedded cover, nothing besides the metadata MUST be uploaded for the song.

#### Scenario: WAV without cover gets the album cover
- GIVEN a WAV file without an embedded cover that is recognised by fingerprint
- WHEN guests see it in search results
- THEN the Cover Art Archive cover of its album is shown

#### Scenario: Unknown album shows the placeholder
- GIVEN a song without an embedded cover and without a Cover Art Archive cover
- WHEN it is shown to guests
- THEN the placeholder image is shown

### Requirement: Local Songs Play on the TV with Unchanged Controls
In a local party, the TV player MUST play the songs from the chosen folder in the order of the queue. Pause, resume, skip, song end, the progress bar, likes and queue order MUST behave as in Spotify parties. The backend MUST stay the single source of truth for what plays and MUST control the TV over the party-scoped SSE events `local-play`, `local-pause` and `local-resume`. The TV MUST confirm the start of each song, and it MUST report a song that cannot be played, after which the system MUST skip to the next song and hide the failed song from guests.

#### Scenario: Host skips a local song
- GIVEN a local song is playing on the TV
- WHEN the host taps skip on the phone
- THEN the TV starts the next song from the queue
- AND all clients receive `track-changed`

#### Scenario: Song ends normally
- GIVEN a local song plays to its end
- WHEN the TV reports the end
- THEN the next song in the queue starts

#### Scenario: Broken file is skipped
- GIVEN a queued file that the TV cannot decode
- WHEN it is due to play
- THEN the next song starts instead
- AND the broken song is hidden from guests

### Requirement: Music of a Local Party Starts from the Dashboard
The host MUST start the music of a local party with the play button in the host dashboard, like in a Spotify party, without having to click on the TV. When the player is opened from the setup in the same browser tab, the TV MUST become the party's playback device by itself. Browsers allow sound only in a tab the user has interacted with. So only if the browser still blocks sound, or after the TV page was reloaded, the TV MUST show a single button. That button MUST say "Party starten", or "Zugriff erlauben" / "Musikordner erneut wählen" when the folder must be reattached. Until the TV is ready, the party MUST count as having no active playback device.

#### Scenario: Host starts the music from the dashboard
- GIVEN the host opened the player from the setup in the same tab
- WHEN the player page has loaded
- THEN no start button is shown on the TV
- AND the play button in the host dashboard is enabled
- AND pressing it starts the first song on the TV

#### Scenario: Browser blocks sound
- GIVEN the browser does not allow the TV tab to play sound
- WHEN the player page loads
- THEN the TV shows "Party starten"
- AND the dashboard says the player must be opened first until the button was clicked

#### Scenario: Reload in Safari
- GIVEN a local party running in Safari on the TV
- WHEN the page is reloaded
- THEN the host chooses the folder again with "Musikordner erneut wählen"
- AND playback resumes without an extra "Party starten" click

### Requirement: Queue Refills from the Folder
When the queue of a local party would run empty while a song is playing, the system MUST add a random guest-visible song from the folder that is not queued and has not played in this party yet. Auto-filled songs MUST sort below guest additions as in Spotify parties. When every visible song has played, songs MAY repeat. "Warteschlange ist leer" MUST be shown only when the folder has no guest-visible song.

#### Scenario: Refill avoids repeats
- GIVEN a local party where 3 of 200 visible songs have played
- WHEN the queue runs empty
- THEN one of the 197 unplayed songs is added

### Requirement: Blocklist Applies to Local Songs
In a local party, word entries MUST block songs whose title or artist contains the word as defined for Spotify parties. Artist entries MUST block every song whose artist name matches the blocked name, case-insensitively and ignoring accents, including featured artists. Song entries MUST block exactly that song from the folder. The artist search on the blocklist setup page MUST search the artists found in the folder.

#### Scenario: Blocking an artist from the folder
- GIVEN the folder contains songs by "Helene Fischer" and "Helene Fischer feat. Kerstin Ott"
- WHEN the host blocks the artist "Helene Fischer"
- THEN guests cannot add either song

### Requirement: iOS Shows Local Folder Parties as Computer-Only
The iOS app MUST show "Lokaler Ordner" in the party creation choice as a disabled option with the note "Nur am Computer möglich". iOS guests MUST be able to search, add and like songs in a local party like in a Spotify party.

#### Scenario: iOS host sees the disabled option
- GIVEN a host creates a party in the iOS app
- WHEN the provider choice is shown
- THEN "Lokaler Ordner" is visible but cannot be selected
- AND the note "Nur am Computer möglich" is shown

#### Scenario: iOS guest in a local party
- GIVEN an iOS guest joined a local party
- WHEN the guest searches "Queen"
- THEN results come from the party's folder catalogue

### Requirement: Unknown Songs Are Identified by Audio Fingerprint in the Background
The system MUST look up the audio fingerprint of every audio file that still has no artist or no title after the immediate recognition in the AcoustID database. Songs named by tags, file name or the host MUST NOT be looked up. The lookup MUST NOT block search, setup or playback. A match MUST set artist, title and, where available, album, with the source "Fingerabdruck".

#### Scenario: Named song is not looked up
- GIVEN a file "ABBA - Super Trouper.mp3"
- WHEN the folder is scanned
- THEN the song is listed as "ABBA – Super Trouper"
- AND no fingerprint of it is sent to AcoustID

#### Scenario: Nameless file is recognised by sound
- GIVEN a file "track07.wav" without tags whose audio is "Bohemian Rhapsody" by Queen
- WHEN the background recognition reaches the file
- THEN the song becomes findable as "Queen – Bohemian Rhapsody"

### Requirement: Fingerprint Lookups Go Through the Backend
The backend MUST hold the AcoustID API key and MUST limit lookups to at most 3 requests per second across all parties. Without a configured key, fingerprint recognition MUST be skipped and the host MUST see "Erkennung per Fingerabdruck ist nicht eingerichtet."

#### Scenario: Rate limit is shared
- GIVEN two local parties scan their folders at the same time
- WHEN fingerprint lookups are sent to AcoustID
- THEN no more than 3 lookups per second leave the backend in total

#### Scenario: Missing API key
- GIVEN the backend runs without an AcoustID key
- WHEN a host chooses a folder
- THEN songs are recognised from tags and names only
- AND the host sees "Erkennung per Fingerabdruck ist nicht eingerichtet."

### Requirement: The Best Fitting Recording and Album Are Used
A recording whose known duration differs from the file by more than 30 seconds MUST NOT be used. If several recordings fit, the one with the closest duration range and then the most AcoustID sources MUST be used. The album MUST be a regular release of the song's artist if there is one, before compilations, live albums and remixes.

#### Scenario: Recording with a different length is not used
- GIVEN an unknown file of 367 seconds
- AND AcoustID knows "Adele – Hello" (367 s) and "Where Are Ü Now" (246 s) for its fingerprint
- WHEN the lookup finishes
- THEN the song becomes "Adele – Hello"

#### Scenario: Studio album wins over a sampler
- GIVEN an unknown file recognised as "ABBA – Super Trouper"
- AND AcoustID lists the sampler "The 80's Collection" before the album "Super Trouper"
- WHEN the lookup finishes
- THEN the album is "Super Trouper"
