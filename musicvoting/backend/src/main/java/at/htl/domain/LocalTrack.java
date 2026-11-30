package at.htl.domain;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One audio file of a local folder party (table {@code local_track}). The file itself stays on
 * the TV laptop and is never renamed; this row only remembers "this file is this song"
 * (local-library spec "Folder Access Is Read-Only and Files Are Never Changed").
 */
@Entity
@Table(name = "local_track")
public class LocalTrack extends PanacheEntityBase {

    /** Where the artist/title came from. A {@link #HOST} correction is never overwritten. */
    public enum Source { TAG, FILENAME, FINGERPRINT, HOST, UNKNOWN }

    /** Only {@link #OK} tracks are visible to guests (design D7). */
    public enum Status { OK, UNKNOWN, UNPLAYABLE, MISSING, DUPLICATE, FAILED }

    /** Progress of the background AcoustID recognition for this file. */
    public enum FingerprintState { PENDING, DONE, NO_MATCH, SKIPPED }

    /** URI prefix of local tracks in the queue and in blocklist song entries. */
    public static final String URI_PREFIX = "local:";

    @Id
    @GeneratedValue
    public UUID id;

    @Column(name = "party_id", nullable = false)
    public String partyId;

    /** {@code relativePath|size}: finds the file again after a TV reload without rereading it. */
    @Column(name = "file_key", nullable = false)
    public String fileKey;

    @Column(name = "content_hash")
    public String contentHash;

    @Column(name = "mime_type")
    public String mimeType;

    @Column(name = "duration_ms")
    public Integer durationMs;

    public String artist;
    public String title;
    public String album;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    public Source source;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    public Status status;

    /** Result of {@code canPlayType} in the TV browser, sent with the catalogue. */
    @Column(nullable = false)
    public boolean playable = true;

    @Column(name = "duplicate_of")
    public UUID duplicateOf;

    @Column(name = "mb_recording_id")
    public String mbRecordingId;

    @Column(name = "mb_release_group_id")
    public String mbReleaseGroupId;

    // Lazy: search and refill read many rows and never need the image bytes.
    @Basic(fetch = FetchType.LAZY)
    @Column(name = "cover_thumb")
    public byte[] coverThumb;

    /** True when {@link #coverThumb} is set; read instead of the lazy bytes. */
    @Column(name = "has_cover", nullable = false)
    public boolean hasCover;

    @Column(name = "cover_url")
    public String coverUrl;

    @Enumerated(EnumType.STRING)
    @Column(name = "fingerprint_state", nullable = false)
    public FingerprintState fingerprintState = FingerprintState.PENDING;

    /** Set once the track started playing; the refill prefers unplayed tracks (design D13). */
    @Column(nullable = false)
    public boolean played;

    @Column(name = "created_at", nullable = false)
    public OffsetDateTime createdAt;

    /** The URI used in queue entries and blocklist song entries. */
    public String uri() {
        return URI_PREFIX + id;
    }
}
