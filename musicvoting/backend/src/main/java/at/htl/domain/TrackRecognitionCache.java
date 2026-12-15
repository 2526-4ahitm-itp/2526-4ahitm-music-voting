package at.htl.domain;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;

import java.time.Duration;
import java.time.OffsetDateTime;

/**
 * AcoustID results shared across parties (table {@code track_recognition_cache}), keyed by a
 * checksum of the file content. Holds no path, party or host data, so the unknown songs of a
 * folder are looked up once and known at once in later parties. Host corrections never go here
 * (local-library spec "Recognition Results Are Cached Across Parties"). Entries expire, so a
 * wrong or missing match does not stay forever.
 */
@Entity
@Table(name = "track_recognition_cache")
public class TrackRecognitionCache extends PanacheEntityBase {

    /**
     * Increase this whenever the choice of recording or album changes (AcoustIdClient): older
     * entries are then ignored and looked up again.
     */
    public static final int MATCHER_VERSION = 1;

    /** How long a match is used. */
    public static final Duration MATCH_TTL = Duration.ofDays(90);

    /** Shorter than a match: AcoustID may learn the song in the meantime. */
    public static final Duration NO_MATCH_TTL = Duration.ofDays(30);

    @Id
    @Column(name = "content_hash")
    public String contentHash;

    public String artist;
    public String title;
    public String album;

    @Column(name = "mb_recording_id")
    public String mbRecordingId;

    @Column(name = "mb_release_group_id")
    public String mbReleaseGroupId;

    /** False when AcoustID knew no match; caching that avoids asking again. */
    @Column(nullable = false)
    public boolean matched;

    /** {@link #MATCHER_VERSION} at the time of the lookup. */
    @Column(name = "matcher_version", nullable = false)
    public int matcherVersion;

    @Column(name = "created_at", nullable = false)
    public OffsetDateTime createdAt;

    /** False for expired entries and those of an older matcher. */
    public boolean isUsable(OffsetDateTime now) {
        return matcherVersion == MATCHER_VERSION
                && createdAt.plus(matched ? MATCH_TTL : NO_MATCH_TTL).isAfter(now);
    }
}
