## ADDED Requirements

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

## MODIFIED Requirements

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

## REMOVED Requirements

### Requirement: Every Song Is Identified by Audio Fingerprint in the Background
**Reason**: Most songs already have a name; looking them up replaced good data with wrong albums.
**Migration**: Replaced by "Unknown Songs Are Identified by Audio Fingerprint in the Background". Wrong tags are corrected by the host.
