package at.htl.domain;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;

import java.time.OffsetDateTime;

/**
 * AcoustID results shared across parties (table {@code track_recognition_cache}), keyed by a
 * checksum of the file content. Holds no path, party or host data, so a folder that was
 * recognised once is recognised instantly in any later party. Host corrections never go here
 * (local-library spec "Recognition Results Are Cached Across Parties").
 */
@Entity
@Table(name = "track_recognition_cache")
public class TrackRecognitionCache extends PanacheEntityBase {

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

    @Column(name = "created_at", nullable = false)
    public OffsetDateTime createdAt;
}
