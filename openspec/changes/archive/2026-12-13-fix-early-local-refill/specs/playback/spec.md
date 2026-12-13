# Spec Delta: playback

## MODIFIED Requirements

### Requirement: Empty Queue Behavior
While a song is playing and the queue would otherwise contain no further songs, the system MUST automatically refill the queue so playback continues, instead of stopping:
- If the party has a default playlist set, the system MUST add songs from that default playlist.
- If the party has no default playlist set, the system MUST add similar songs (the artist top-tracks / Top-Charts / search chain defined in `provider/spec.md`).

Auto-filled songs MUST be added to the bottom of the queue and MUST sort below any guest-added song, so that guest adds and upvotes always take precedence. Auto-filled songs are ordinary queue entries that guests may also vote on.

Because the refill chain ends in a Spotify search backstop, refill MUST yield a next song whenever Spotify is reachable; the system MUST stop or pause and show the "Warteschlange ist leer" state only when every source including search genuinely yields nothing. Refill MUST be evaluated server-side when the TV player asks for a preload about 3 seconds before the playing song ends (`POST /track/prepare-next`) and on a track advance. It MUST NOT happen right after a song starts, so that guests can add their own songs while it plays; this applies to Spotify and local folder parties alike, including the first song of a party.

#### Scenario: Last guest song finishes, default playlist set
- GIVEN the party has a default playlist set
- AND only song X is in the queue and it is playing
- WHEN song X ends and no other guest songs are queued
- THEN the system adds songs from the default playlist to the bottom of the queue
- AND the next song starts automatically
- AND the dashboard does NOT show a stopped "Warteschlange ist leer" state

#### Scenario: Last guest song finishes, no default playlist
- GIVEN the party has no default playlist set
- AND only song X is in the queue and it is playing
- WHEN song X ends and no other guest songs are queued
- THEN the system adds a similar song (artist top-tracks / Top-Charts / search chain) to the bottom of the queue
- AND the next song starts automatically

#### Scenario: Guest song outranks auto-filled songs
- GIVEN the queue currently holds only auto-filled songs below the playing song
- WHEN a guest adds a new song
- THEN the guest's song sorts above all auto-filled songs
- AND the guest's song plays before any auto-filled song

#### Scenario: Refill yields nothing
- GIVEN the party has no default playlist set
- AND every refill source including Spotify search yields nothing (e.g. Spotify is unreachable)
- WHEN the playing song ends with no other guest songs queued
- THEN the dashboard displays "Warteschlange ist leer"
- AND no further song starts automatically

#### Scenario: First song of a local party is not followed by an instant refill
- GIVEN a local folder party whose TV player is ready and whose queue is empty
- WHEN a guest adds one song and it starts playing
- THEN the queue shows only that song
- AND no auto-filled song is added until about 3 seconds before that song ends
