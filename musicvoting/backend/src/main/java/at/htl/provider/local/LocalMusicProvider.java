package at.htl.provider.local;

import at.htl.domain.LocalTrack;
import at.htl.domain.Party;
import at.htl.domain.PartyEntity;
import at.htl.domain.QueueEntry;
import at.htl.endpoints.LoginEvent;
import at.htl.endpoints.LoginEventBus;
import at.htl.provider.MusicProvider;
import at.htl.service.BlocklistService;
import at.htl.service.QueueQueries;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * Music provider for parties that play a folder on the TV laptop (design D1). Search and refill
 * read the party's {@code local_track} catalogue; play, pause and resume are sent to the TV as SSE
 * commands ({@code local-play}, {@code local-pause}, {@code local-resume}) because the audio file
 * exists only there. Queue, likes and progress use the same DB code as Spotify parties.
 */
@ApplicationScoped
public class LocalMusicProvider implements MusicProvider {

    /** Guest search hint values, the same codes the Spotify provider uses. */
    static final String HIDDEN_HINT_ARTIST = "ARTIST";
    static final String HIDDEN_HINT_SOME = "SOME";
    static final String NO_DEVICE_MESSAGE = "Der TV-Player ist noch nicht gestartet.";

    @Inject
    LocalLibraryService library;

    @Inject
    QueueQueries queueQueries;

    @Inject
    BlocklistService blocklistService;

    @Inject
    LoginEventBus eventBus;

    // --- search ---

    @Override
    public Map<String, Object> searchTracks(Party party, String query, boolean guest) {
        String partyId = party.id().value();
        List<LocalTrack> tracks = query == null || query.isBlank()
                ? library.randomVisible(partyId, 10)
                : library.visible(partyId, query, 25);
        return toResult(party, tracks, query, guest, true);
    }

    /** Max. songs shown as suggestions (search spec "Focused Empty Search Field Shows Suggestions"). */
    static final int SUGGESTION_LIMIT = 10;

    /**
     * Random guest-visible folder songs that are not in the queue (design D2). The random pick
     * is larger than the limit so that queued songs can be dropped and still 10 remain. Random
     * on every call: tapping into the field again shows other songs, which helps guests browse
     * a folder they do not know. No {@code hiddenHint}: the guest did not search for anything.
     */
    @Override
    public Map<String, Object> suggestTracks(Party party, boolean guest) {
        String partyId = party.id().value();
        Set<String> queued = queueQueries.queuedUris(partyId);
        List<LocalTrack> tracks = library.randomVisible(partyId, SUGGESTION_LIMIT + queued.size()).stream()
                .filter(t -> !queued.contains(t.uri()))
                .limit(SUGGESTION_LIMIT)
                .toList();
        return toResult(party, tracks, "", guest, false);
    }

    /**
     * Search-shaped result with the party blocklist applied (search spec "Blocklisted Search
     * Results Cannot Be Added"): for guests, songs by a banned artist are removed; every other
     * blocked song stays and is flagged {@code blocked}. Shared by search and suggestions so
     * both treat the blocklist the same way.
     *
     * @param withHint add the guest {@code hiddenHint} (search only)
     */
    private Map<String, Object> toResult(Party party, List<LocalTrack> tracks, String query,
                                         boolean guest, boolean withHint) {
        BlocklistService.Blocklist blocklist = blocklistService.load(party.id().value());
        List<Object> items = new ArrayList<>();
        boolean removedAny = false;
        boolean queryIsBannedArtist = blocklist.isBannedArtistName(query);
        for (LocalTrack t : tracks) {
            List<String> keys = LocalLibraryService.artistKeys(t.artist);
            if (guest && blocklist.isArtistBlocked(keys)) {
                removedAny = true;
                String q = LocalLibraryService.normalizeArtist(query);
                if (LocalLibraryService.splitArtists(t.artist).stream()
                        .anyMatch(n -> LocalLibraryService.normalizeArtist(n).equals(q))) {
                    queryIsBannedArtist = true;
                }
                continue;
            }
            Map<String, Object> item = toTrackJson(party, t);
            item.put("blocked", isBlocked(blocklist, t));
            items.add(item);
        }
        Map<String, Object> json = new HashMap<>();
        json.put("tracks", new HashMap<>(Map.of("items", items)));
        if (guest && withHint) {
            json.put("hiddenHint", queryIsBannedArtist ? HIDDEN_HINT_ARTIST : removedAny ? HIDDEN_HINT_SOME : null);
        }
        return json;
    }

    @Override
    public List<Map<String, Object>> searchArtists(Party party, String query) {
        return library.searchArtists(party.id().value(), query);
    }

    @Override
    public Response getTrack(Party party, String id) {
        try {
            return library.findVisible(party.id().value(), UUID.fromString(stripPrefix(id)))
                    .map(t -> Response.ok(toTrackJson(party, t)).build())
                    .orElse(notFound());
        } catch (IllegalArgumentException e) {
            return notFound();
        }
    }

    // --- queue ---

    @Override
    @Transactional
    public Response addTracksToPlaylist(Party party, List<String> uris) {
        String partyId = party.id().value();
        BlocklistService.Blocklist blocklist = blocklistService.load(partyId);
        for (String uri : uris) {
            if (queueQueries.isWaiting(partyId, uri)) {
                return error(Response.Status.CONFLICT, "Song ist schon in der Warteschlange.");
            }
            Optional<LocalTrack> track = findTrack(partyId, uri);
            if (track.isEmpty()) {
                return notFound();
            }
            if (isBlocked(blocklist, track.get())) {
                return error(Response.Status.FORBIDDEN, "Nicht erlaubt.");
            }
            persistEntry(party, track.get(), false);
        }
        return Response.ok(Map.of("status", "added")).build();
    }

    @Override
    public Response removeTrack(Party party, String uri) {
        return queueQueries.removeWaiting(party.id().value(), uri);
    }

    @Override
    public List<Map<String, Object>> getQueue(Party party) {
        return queueQueries.queue(party.id().value());
    }

    @Override
    public List<Map<String, Object>> getQueueForDevice(Party party, String deviceId) {
        return queueQueries.queueForDevice(party.id().value(), deviceId);
    }

    @Override
    public Response toggleVote(Party party, String trackUri, String deviceId) {
        return queueQueries.toggleVote(party.id().value(), trackUri, deviceId);
    }

    /** Local parties have no external playlist to write; accepted as a no-op. */
    @Override
    public Response overwritePlaylist(Party party, List<String> uris) {
        return Response.ok(Map.of("status", "ignored")).build();
    }

    // --- playback on the TV ---

    /**
     * Starts a track on the TV. The DB is the source of truth: the progress model starts now and
     * the TV gets {@code local-play}. Refused while the TV has not unlocked audio (design D12).
     */
    @Override
    @Transactional
    public Response play(Party party, String uri) {
        if (!party.isLocalPlayerReady()) {
            return error(Response.Status.BAD_REQUEST, NO_DEVICE_MESSAGE);
        }
        Optional<LocalTrack> track = findTrack(party.id().value(), uri);
        if (track.isEmpty()) {
            return notFound();
        }
        PartyEntity pe = PartyEntity.findById(party.id().value());
        if (pe != null) {
            pe.playbackStartedAt = OffsetDateTime.now();
            pe.pausedPositionMs = null;
        }
        library.markPlayed(party.id().value(), track.get().id);
        party.recordPlayed(uri);
        emit(party, "local-play", Map.of("trackId", track.get().id.toString(), "uri", uri, "positionMs", "0"));
        Log.infof("[local] PLAY party=%s track=%s", party.id().value(), track.get().id);
        return Response.ok(Map.of("status", "playing")).build();
    }

    @Override
    @Transactional
    public Response playNextAndRemove(Party party) {
        String partyId = party.id().value();
        PartyEntity pe = PartyEntity.findById(partyId);
        if (pe == null) {
            return notFound();
        }
        String currentId = pe.currentlyPlayingEntryId != null ? pe.currentlyPlayingEntryId.toString() : null;
        Map<String, Object> next = nextAfter(partyId, currentId);
        if (next == null) {
            refillQueue(party);
            next = nextAfter(partyId, currentId);
        }
        if (next == null) {
            if (pe.currentlyPlayingEntryId != null) {
                QueueEntry.delete("id", pe.currentlyPlayingEntryId);
                pe.currentlyPlayingEntryId = null;
            }
            pe.playbackStartedAt = null;
            pe.pausedPositionMs = null;
            emit(party, "local-pause", Map.of());
            return Response.ok(Map.of("status", "empty", "message", "Warteschlange ist leer")).build();
        }
        Response playResponse = play(party, (String) next.get("uri"));
        if (playResponse.getStatus() < 200 || playResponse.getStatus() >= 300) {
            return playResponse;
        }
        if (pe.currentlyPlayingEntryId != null) {
            // Bulk delete: a parallel "next" may already have removed it (playback spec
            // "Advance Tolerates an Already Removed Finished Entry").
            QueueEntry.delete("id", pe.currentlyPlayingEntryId);
        }
        pe.currentlyPlayingEntryId = UUID.fromString((String) next.get("id"));
        return Response.ok(Map.of("status", "playing", "trackName", next.get("name"))).build();
    }

    @Override
    @Transactional
    public Response startFirstSongWithoutRemoving(Party party) {
        List<Map<String, Object>> queue = getQueue(party);
        if (queue.isEmpty()) {
            return Response.ok(Map.of("status", "empty", "message", "Warteschlange ist leer")).build();
        }
        Map<String, Object> first = queue.get(0);
        Response playResponse = play(party, (String) first.get("uri"));
        if (playResponse.getStatus() < 200 || playResponse.getStatus() >= 300) {
            return playResponse;
        }
        PartyEntity pe = PartyEntity.findById(party.id().value());
        if (pe != null) {
            pe.currentlyPlayingEntryId = UUID.fromString((String) first.get("id"));
        }
        Map<String, Object> payload = new HashMap<>();
        payload.put("status", "playing");
        payload.put("track", first);
        return Response.ok(payload).build();
    }

    @Override
    @Transactional
    public Response pausePlayback(Party party) {
        if (!party.isLocalPlayerReady()) {
            return error(Response.Status.BAD_REQUEST, NO_DEVICE_MESSAGE);
        }
        PartyEntity pe = PartyEntity.findById(party.id().value());
        if (pe != null && pe.playbackStartedAt != null && pe.pausedPositionMs == null) {
            pe.pausedPositionMs = Duration.between(pe.playbackStartedAt, OffsetDateTime.now()).toMillis();
        }
        emit(party, "local-pause", Map.of());
        return Response.ok(Map.of("status", "paused")).build();
    }

    @Override
    @Transactional
    public Response resumePlayback(Party party) {
        if (!party.isLocalPlayerReady()) {
            return error(Response.Status.BAD_REQUEST, NO_DEVICE_MESSAGE);
        }
        PartyEntity pe = PartyEntity.findById(party.id().value());
        if (pe == null || pe.currentlyPlayingEntryId == null) {
            return Response.ok(Map.of("status", "idle")).build();
        }
        long position = pe.pausedPositionMs != null ? pe.pausedPositionMs : queueQueries.currentPositionMs(party.id().value());
        pe.playbackStartedAt = OffsetDateTime.now().minus(Duration.ofMillis(position));
        pe.pausedPositionMs = null;
        QueueEntry current = QueueEntry.findById(pe.currentlyPlayingEntryId);
        if (current != null) {
            emit(party, "local-resume", Map.of("trackId", stripPrefix(current.trackUri), "uri", current.trackUri,
                    "positionMs", String.valueOf(position)));
        }
        return Response.ok(Map.of("status", "playing")).build();
    }

    @Override
    public Response getCurrentPlayback(Party party) {
        Map<String, Object> payload = queueQueries.currentPlayback(party.id().value(), null);
        return payload != null
                ? Response.ok(payload).build()
                : Response.ok(Map.of("isPlaying", false, "progressMs", 0)).build();
    }

    /**
     * What the TV needs after it unlocked audio: the current song and where to continue
     * (design D6). Null when nothing is playing.
     */
    @Transactional
    public Map<String, Object> resumeState(Party party) {
        PartyEntity pe = PartyEntity.findById(party.id().value());
        if (pe == null || pe.currentlyPlayingEntryId == null) {
            return null;
        }
        QueueEntry current = QueueEntry.findById(pe.currentlyPlayingEntryId);
        if (current == null) {
            return null;
        }
        Map<String, Object> state = new HashMap<>();
        state.put("trackId", stripPrefix(current.trackUri));
        state.put("uri", current.trackUri);
        state.put("positionMs", queueQueries.currentPositionMs(party.id().value()));
        state.put("paused", pe.pausedPositionMs != null || pe.playbackStartedAt == null);
        return state;
    }

    /**
     * Tops the queue up with one random visible song that is not queued and has not played in this
     * party yet; when every song has played, played songs may come again (design D13).
     */
    @Override
    @Transactional
    public void refillQueue(Party party) {
        String partyId = party.id().value();
        PartyEntity pe = PartyEntity.findById(partyId);
        String currentId = pe != null && pe.currentlyPlayingEntryId != null ? pe.currentlyPlayingEntryId.toString() : null;
        if (nextAfter(partyId, currentId) != null) {
            return;
        }
        Set<String> queued = new HashSet<>();
        for (QueueEntry e : QueueEntry.<QueueEntry>list("partyId", partyId)) {
            queued.add(e.trackUri);
        }
        BlocklistService.Blocklist blocklist = blocklistService.load(partyId);
        List<LocalTrack> candidates = library.randomVisible(partyId, LocalLibraryService.MAX_TRACKS).stream()
                .filter(t -> !queued.contains(t.uri()) && !isBlocked(blocklist, t))
                .toList();
        Optional<LocalTrack> pick = candidates.stream().filter(t -> !t.played).findFirst();
        if (pick.isEmpty()) {
            pick = candidates.stream().findFirst();
        }
        pick.ifPresent(t -> persistEntry(party, t, true));
    }

    // --- helpers ---

    private Map<String, Object> nextAfter(String partyId, String currentEntryId) {
        return queueQueries.queue(partyId).stream()
                .filter(t -> !t.get("id").toString().equals(currentEntryId))
                .findFirst()
                .orElse(null);
    }

    private Optional<LocalTrack> findTrack(String partyId, String uri) {
        try {
            return library.findVisible(partyId, UUID.fromString(stripPrefix(uri)));
        } catch (IllegalArgumentException | NullPointerException e) {
            return Optional.empty();
        }
    }

    private void persistEntry(Party party, LocalTrack t, boolean autofilled) {
        QueueEntry entry = new QueueEntry();
        entry.partyId = party.id().value();
        entry.trackUri = t.uri();
        entry.trackName = t.title;
        entry.artistName = t.artist;
        entry.albumName = t.album;
        entry.imageUrl = coverUrl(party, t);
        entry.durationMs = t.durationMs;
        entry.addedAt = OffsetDateTime.now();
        entry.autofilled = autofilled;
        entry.persist();
    }

    static boolean isBlocked(BlocklistService.Blocklist blocklist, LocalTrack t) {
        return blocklist.isBlocked(t.uri(), t.title, LocalLibraryService.artistKeys(t.artist),
                t.artist == null ? List.of() : List.of(t.artist));
    }

    /** Search/track JSON in the same shape as Spotify results, so clients need no special case. */
    static Map<String, Object> toTrackJson(Party party, LocalTrack t) {
        Map<String, Object> item = new HashMap<>();
        item.put("id", t.id.toString());
        item.put("uri", t.uri());
        item.put("name", t.title);
        item.put("artists", List.of(Map.of("id", LocalLibraryService.ARTIST_KEY_PREFIX
                + LocalLibraryService.normalizeArtist(t.artist), "name", t.artist)));
        String cover = coverUrl(party, t);
        item.put("album", Map.of("name", t.album == null ? "" : t.album,
                "images", cover == null ? List.of() : List.of(Map.of("url", cover))));
        item.put("duration_ms", t.durationMs);
        return item;
    }

    /** Embedded thumbnail served by the backend, else the Cover Art Archive link, else none (design D10). */
    public static String coverUrl(Party party, LocalTrack t) {
        if (t.hasCover) {
            return "/api/party/" + party.id().value() + "/local/tracks/" + t.id + "/cover";
        }
        return t.coverUrl;
    }

    static String stripPrefix(String uri) {
        return uri != null && uri.startsWith(LocalTrack.URI_PREFIX) ? uri.substring(LocalTrack.URI_PREFIX.length()) : uri;
    }

    private void emit(Party party, String type, Map<String, String> data) {
        Map<String, String> payload = new HashMap<>(data);
        payload.put("source", "web");
        payload.put("partyId", party.id().value());
        eventBus.emit(new LoginEvent(type, Instant.now(), payload));
    }

    private static Response error(Response.Status status, String message) {
        return Response.status(status).entity(Map.of("error", message)).type(MediaType.APPLICATION_JSON).build();
    }

    private static Response notFound() {
        return error(Response.Status.NOT_FOUND, "Song nicht gefunden.");
    }
}
