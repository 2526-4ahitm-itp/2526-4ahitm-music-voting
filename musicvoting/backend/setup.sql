-- MusicVoting — initial schema
-- Runs automatically via docker-entrypoint-initdb.d on first container start.

CREATE TABLE party (
    id              VARCHAR     PRIMARY KEY,
    provider_kind   VARCHAR     NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    pin             VARCHAR(5)  NOT NULL DEFAULT '',
    host_pin        VARCHAR(5),
    ended_at        TIMESTAMPTZ,
    default_playlist_id VARCHAR,
    spotify_refresh_token TEXT
);

CREATE TABLE queue_entry (
    id          UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    party_id    VARCHAR     NOT NULL REFERENCES party(id) ON DELETE CASCADE,
    track_uri   VARCHAR     NOT NULL,
    track_name  VARCHAR     NOT NULL,
    artist_name VARCHAR     NOT NULL,
    album_name  VARCHAR,
    image_url   TEXT,
    duration_ms INTEGER,
    added_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    autofilled  BOOLEAN     NOT NULL DEFAULT FALSE
    -- No (party_id, track_uri) uniqueness: a song that is currently playing may be
    -- queued again, so the same track URI can appear twice (the playing one + a waiting one).
);

CREATE TABLE vote (
    id              UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    queue_entry_id  UUID        NOT NULL REFERENCES queue_entry(id) ON DELETE CASCADE,
    device_id       VARCHAR     NOT NULL,
    voted_at        TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (queue_entry_id, device_id)
);

-- Per-party blocklist (words, artists, songs). Artists and songs are matched by their
-- Spotify ID/URI, not by name, so namesakes are not blocked and features are caught.
-- The UNIQUE constraint makes adding the same entry twice a no-op.
CREATE TABLE blocklist_entry (
    id          UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    party_id    VARCHAR     NOT NULL REFERENCES party(id) ON DELETE CASCADE,
    kind        VARCHAR     NOT NULL,   -- 'WORD' | 'ARTIST' | 'TRACK'
    value       VARCHAR     NOT NULL,   -- WORD: lower-case word; ARTIST: Spotify artist ID; TRACK: spotify:track:… URI
    label       VARCHAR,                -- display name only (artist name, "Title – Artist", or the word)
    image_url   TEXT,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (party_id, kind, value)
);

-- Local music folder parties (change add-local-folder-provider). The audio stays on the TV
-- laptop; this table only maps a file (relative path + size) to the recognised song.
-- Files are never renamed. Rows go with the party via ON DELETE CASCADE.
CREATE TABLE local_track (
    id                  UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    party_id            VARCHAR     NOT NULL REFERENCES party(id) ON DELETE CASCADE,
    file_key            VARCHAR     NOT NULL,   -- "relative/path.mp3|sizeInBytes"
    content_hash        VARCHAR,                -- SHA-256 of the first 1 MB + size (identical files, cache key)
    mime_type           VARCHAR,
    duration_ms         INTEGER,
    artist              VARCHAR,
    title               VARCHAR,
    album               VARCHAR,
    source              VARCHAR     NOT NULL,   -- 'TAG' | 'FILENAME' | 'FINGERPRINT' | 'HOST' | 'UNKNOWN'
    status              VARCHAR     NOT NULL,   -- 'OK' | 'UNKNOWN' | 'UNPLAYABLE' | 'MISSING' | 'DUPLICATE' | 'FAILED'
    playable            BOOLEAN     NOT NULL DEFAULT TRUE,
    duplicate_of        UUID,
    mb_recording_id     VARCHAR,
    mb_release_group_id VARCHAR,
    cover_thumb         BYTEA,                  -- embedded cover, max. 200 x 200 px JPEG
    has_cover           BOOLEAN     NOT NULL DEFAULT FALSE, -- cover_thumb is set (avoids loading the bytes)
    cover_url           TEXT,                   -- Cover Art Archive URL when no embedded cover
    fingerprint_state   VARCHAR     NOT NULL DEFAULT 'PENDING', -- 'PENDING' | 'DONE' | 'NO_MATCH' | 'SKIPPED'
    played              BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (party_id, file_key)
);
CREATE INDEX local_track_party_idx ON local_track (party_id);

-- AcoustID results of songs without a name, shared across parties and keyed by file checksum.
-- Holds no path, party or host data. Expiry and version check: TrackRecognitionCache.java.
CREATE TABLE track_recognition_cache (
    content_hash        VARCHAR     PRIMARY KEY,
    artist              VARCHAR,
    title               VARCHAR,
    album               VARCHAR,
    mb_recording_id     VARCHAR,
    mb_release_group_id VARCHAR,
    matched             BOOLEAN     NOT NULL,   -- FALSE: AcoustID knew no match
    matcher_version     INTEGER     NOT NULL,   -- entries of an older matcher are looked up again
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Resolve circular reference: party → queue_entry (added after queue_entry exists)
ALTER TABLE party
    ADD COLUMN currently_playing_entry_id UUID REFERENCES queue_entry(id) ON DELETE SET NULL;

ALTER TABLE party ADD COLUMN playback_started_at TIMESTAMPTZ;
ALTER TABLE party ADD COLUMN paused_position_ms  BIGINT;

-- Active parties must have unique PINs; ended parties free their PIN slot
CREATE UNIQUE INDEX party_pin_active_idx ON party (pin) WHERE ended_at IS NULL;
CREATE UNIQUE INDEX party_host_pin_active_idx ON party (host_pin) WHERE ended_at IS NULL;
