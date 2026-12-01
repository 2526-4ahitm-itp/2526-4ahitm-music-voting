package at.htl.service;

import at.htl.domain.PartyEntity;
import at.htl.domain.QueueEntry;
import at.htl.domain.Vote;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Provider-independent queue, like and progress reads/writes on the database. The queue lives
 * only in the DB (never in Spotify or on the TV), so Spotify and local folder parties share this
 * code instead of each keeping a copy (change add-local-folder-provider, design D1).
 */
@ApplicationScoped
public class QueueQueries {

    /** Playing entry first, then guest adds before auto-fills, then likes desc, then FIFO. */
    private static final String ORDER =
            "ORDER BY COALESCE(p.currently_playing_entry_id = qe.id, FALSE) DESC, qe.autofilled ASC, COUNT(v.id) DESC, qe.added_at ASC";

    @Inject
    EntityManager em;

    /** The party's queue in display order, without per-device like state. */
    @Transactional
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> queue(String partyId) {
        List<Object[]> rows = em.createNativeQuery(
                "SELECT qe.id, qe.track_uri, qe.track_name, qe.artist_name, qe.album_name, " +
                "qe.image_url, qe.duration_ms, COUNT(v.id) AS like_count, " +
                "COALESCE(p.currently_playing_entry_id = qe.id, FALSE) AS is_currently_playing " +
                "FROM queue_entry qe " +
                "LEFT JOIN vote v ON v.queue_entry_id = qe.id " +
                "LEFT JOIN party p ON p.id = qe.party_id " +
                "WHERE qe.party_id = :partyId " +
                "GROUP BY qe.id, p.currently_playing_entry_id " + ORDER
        ).setParameter("partyId", partyId).getResultList();
        return rows.stream().map(row -> {
            Map<String, Object> entry = trackPayload(row);
            entry.put("likeCount", ((Number) row[7]).longValue());
            entry.put("isCurrentlyPlaying", Boolean.TRUE.equals(row[8]));
            return entry;
        }).toList();
    }

    /** Like {@link #queue} plus {@code hasVoted} for the given device. */
    @Transactional
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> queueForDevice(String partyId, String deviceId) {
        List<Object[]> rows = em.createNativeQuery(
                "SELECT qe.id, qe.track_uri, qe.track_name, qe.artist_name, qe.album_name, " +
                "qe.image_url, qe.duration_ms, COUNT(v.id) AS like_count, " +
                "COUNT(CASE WHEN v.device_id = :deviceId THEN 1 END) > 0 AS has_voted, " +
                "COALESCE(p.currently_playing_entry_id = qe.id, FALSE) AS is_currently_playing " +
                "FROM queue_entry qe " +
                "LEFT JOIN vote v ON v.queue_entry_id = qe.id " +
                "LEFT JOIN party p ON p.id = qe.party_id " +
                "WHERE qe.party_id = :partyId " +
                "GROUP BY qe.id, p.currently_playing_entry_id " + ORDER
        ).setParameter("partyId", partyId)
         .setParameter("deviceId", deviceId)
         .getResultList();
        return rows.stream().map(row -> {
            Map<String, Object> entry = trackPayload(row);
            entry.put("likeCount", ((Number) row[7]).longValue());
            entry.put("hasVoted", Boolean.TRUE.equals(row[8]));
            entry.put("isCurrentlyPlaying", Boolean.TRUE.equals(row[9]));
            return entry;
        }).toList();
    }

    /**
     * The currently playing entry with like count and DB-computed progress, or {@code null}.
     *
     * @param cachedIsPlaying the provider's own knowledge of play/pause, or null to derive it
     *                        from the DB (started and not paused)
     */
    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> currentPlayback(String partyId, Boolean cachedIsPlaying) {
        PartyEntity partyEntity = PartyEntity.findById(partyId);
        if (partyEntity == null || partyEntity.currentlyPlayingEntryId == null) {
            return null;
        }
        List<Object[]> rows = em.createNativeQuery(
                "SELECT qe.id, qe.track_uri, qe.track_name, qe.artist_name, qe.album_name, " +
                "qe.image_url, qe.duration_ms, COUNT(v.id) AS like_count " +
                "FROM queue_entry qe " +
                "LEFT JOIN vote v ON v.queue_entry_id = qe.id " +
                "WHERE qe.id = :id " +
                "GROUP BY qe.id"
        ).setParameter("id", partyEntity.currentlyPlayingEntryId).getResultList();
        if (rows.isEmpty()) {
            return null;
        }
        Object[] row = rows.get(0);
        Map<String, Object> track = trackPayload(row);
        track.put("likeCount", ((Number) row[7]).longValue());

        boolean isPlaying = cachedIsPlaying != null ? cachedIsPlaying
                : (partyEntity.playbackStartedAt != null && partyEntity.pausedPositionMs == null);
        int progressMs = 0;
        if (partyEntity.pausedPositionMs != null) {
            progressMs = partyEntity.pausedPositionMs.intValue();
        } else if (partyEntity.playbackStartedAt != null) {
            long elapsed = Duration.between(partyEntity.playbackStartedAt, OffsetDateTime.now()).toMillis();
            if (row[6] instanceof Number dur) {
                elapsed = Math.min(elapsed, dur.longValue());
            }
            progressMs = (int) elapsed;
        }
        Map<String, Object> payload = new HashMap<>();
        payload.put("isPlaying", isPlaying);
        payload.put("progressMs", progressMs);
        payload.put("track", track);
        if (isPlaying && partyEntity.playbackStartedAt != null) {
            payload.put("playbackStartedAt", partyEntity.playbackStartedAt.toInstant().toString());
        }
        return payload;
    }

    /**
     * Current position of the playing song in ms from the DB progress model (0 when unknown).
     * The same source {@code /track/current} reports, so a resumed device continues where the
     * party is instead of restarting at 0:00.
     */
    @Transactional
    public long currentPositionMs(String partyId) {
        PartyEntity pe = PartyEntity.findById(partyId);
        if (pe == null) {
            return 0;
        }
        if (pe.pausedPositionMs != null) {
            return Math.max(0, pe.pausedPositionMs);
        }
        if (pe.playbackStartedAt != null) {
            return Math.max(0, Duration.between(pe.playbackStartedAt, OffsetDateTime.now()).toMillis());
        }
        return 0;
    }

    /**
     * Toggles one device's like on a queued song. If the same URI is both playing and queued,
     * the waiting copy (the one shown in the queue) gets the vote.
     */
    @Transactional
    public Response toggleVote(String partyId, String trackUri, String deviceId) {
        PartyEntity pe = PartyEntity.findById(partyId);
        UUID currentEntryId = pe != null ? pe.currentlyPlayingEntryId : null;
        QueueEntry entry = currentEntryId == null ? null
                : QueueEntry.find("partyId = ?1 AND trackUri = ?2 AND id <> ?3",
                    partyId, trackUri, currentEntryId).firstResult();
        if (entry == null) {
            entry = QueueEntry.find("partyId = ?1 AND trackUri = ?2", partyId, trackUri).firstResult();
        }
        if (entry == null) {
            return notInQueue();
        }
        Vote existing = Vote.find("queueEntry = ?1 AND deviceId = ?2", entry, deviceId).firstResult();
        boolean liked;
        if (existing != null) {
            existing.delete();
            liked = false;
        } else {
            Vote vote = new Vote();
            vote.queueEntry = entry;
            vote.deviceId = deviceId;
            vote.votedAt = OffsetDateTime.now();
            vote.persist();
            liked = true;
        }
        long likeCount = Vote.count("queueEntry", entry);
        return Response.ok(Map.of("liked", liked, "likeCount", likeCount)).build();
    }

    /**
     * Removes the waiting copies of a song. The currently playing entry is never deleted here,
     * so removing a re-queued song does not cut off the song that is playing.
     */
    @Transactional
    public Response removeWaiting(String partyId, String uri) {
        PartyEntity pe = PartyEntity.findById(partyId);
        UUID currentEntryId = pe != null ? pe.currentlyPlayingEntryId : null;
        long deleted = currentEntryId == null
                ? QueueEntry.delete("partyId = ?1 AND trackUri = ?2", partyId, uri)
                : QueueEntry.delete("partyId = ?1 AND trackUri = ?2 AND id <> ?3", partyId, uri, currentEntryId);
        if (deleted == 0) {
            return notInQueue();
        }
        return Response.ok(Map.of("status", "removed")).build();
    }

    /** True if the song already waits in the queue (the playing copy does not count). */
    @Transactional
    public boolean isWaiting(String partyId, String uri) {
        PartyEntity pe = PartyEntity.findById(partyId);
        UUID currentEntryId = pe != null ? pe.currentlyPlayingEntryId : null;
        long waiting = currentEntryId == null
                ? QueueEntry.count("partyId = ?1 AND trackUri = ?2", partyId, uri)
                : QueueEntry.count("partyId = ?1 AND trackUri = ?2 AND id <> ?3", partyId, uri, currentEntryId);
        return waiting > 0;
    }

    /**
     * URIs of every song in the party's queue, the playing one included. Suggestions leave
     * these out (search spec "Suggestions Respect Queue and Blocklist"): suggesting a song
     * that is already queued would only lead to "Song ist schon in der Warteschlange.".
     */
    @Transactional
    public Set<String> queuedUris(String partyId) {
        return QueueEntry.<QueueEntry>list("partyId", partyId).stream()
                .map(e -> e.trackUri)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    /** The shared queue-entry JSON shape (Spotify-like: name, artists[], album.images[]). */
    private static Map<String, Object> trackPayload(Object[] row) {
        Map<String, Object> entry = new HashMap<>();
        entry.put("id", row[0].toString());
        entry.put("uri", row[1]);
        entry.put("name", row[2]);
        entry.put("artists", List.of(Map.of("name", row[3] != null ? row[3] : "")));
        entry.put("album", Map.of(
                "name", row[4] != null ? row[4] : "",
                "images", row[5] != null ? List.of(Map.of("url", row[5])) : List.of()
        ));
        entry.put("duration_ms", row[6]);
        return entry;
    }

    private static Response notInQueue() {
        return Response.status(Response.Status.NOT_FOUND)
                .entity(Map.of("error", "Song nicht in der Warteschlange."))
                .type(MediaType.APPLICATION_JSON)
                .build();
    }
}
