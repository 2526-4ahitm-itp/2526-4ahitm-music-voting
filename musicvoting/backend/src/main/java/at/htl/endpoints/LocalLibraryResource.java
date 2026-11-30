package at.htl.endpoints;

import at.htl.domain.LocalTrack;
import at.htl.domain.Party;
import at.htl.domain.PartyRegistry;
import at.htl.domain.ProviderKind;
import at.htl.provider.local.AcoustIdClient;
import at.htl.provider.local.LocalLibraryService;
import at.htl.provider.local.LocalMusicProvider;
import at.htl.provider.local.LocalRecognitionWorker;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.time.Instant;
import java.util.*;

/**
 * Catalogue and TV-player endpoints of local folder parties (change add-local-folder-provider).
 * The TV browser uploads what it read from the folder, sends fingerprints and reports playback;
 * the host corrects song details. Everything except the cover image needs the host PIN.
 */
@Path("/party/{partyId}/local")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class LocalLibraryResource {

    /** Largest catalogue batch the TV may send at once (task 3.2). */
    static final int MAX_BATCH = 200;

    @PathParam("partyId")
    String partyId;

    @Inject
    PartyRegistry partyRegistry;

    @Inject
    LocalLibraryService library;

    @Inject
    LocalMusicProvider provider;

    @Inject
    LocalRecognitionWorker worker;

    @Inject
    AcoustIdClient acoustId;

    @Inject
    LoginEventBus eventBus;

    /** Request body of {@link #upload}. {@code totalFiles} lets the backend flag the 5000 limit. */
    public record UploadRequest(List<LocalLibraryService.TrackUpload> tracks, Integer totalFiles) {
    }

    /** One fingerprint computed in the TV browser. */
    public record FingerprintItem(String trackId, String fingerprint, Integer durationSeconds) {
    }

    /** Uploads a batch of at most 200 files (tags and file-name results, playable flag, cover). */
    @POST
    @Path("/tracks")
    @HostOnly
    public Response upload(UploadRequest request) {
        Party party = localParty();
        if (request == null || request.tracks() == null || request.tracks().size() > MAX_BATCH) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "Höchstens " + MAX_BATCH + " Dateien pro Anfrage.")).build();
        }
        LocalLibraryService.UploadResult result = library.upsert(party.id().value(), request.tracks());
        boolean overLimit = result.limitReached()
                || (request.totalFiles() != null && request.totalFiles() > LocalLibraryService.MAX_TRACKS);
        worker.notifyCatalogChanged(party.id().value(), true);
        Map<String, Object> body = new HashMap<>();
        body.put("created", result.created());
        body.put("updated", result.updated());
        body.put("rejected", result.rejected());
        body.put("limitReached", overLimit);
        body.put("tracks", fileKeyToId(party.id().value()));
        return Response.ok(body).build();
    }

    /** After a TV reload: matches the files the TV sees now against the catalogue (design D6). */
    @POST
    @Path("/reattach")
    @HostOnly
    public Response reattach(Map<String, List<String>> body) {
        Party party = localParty();
        List<String> keys = body == null || body.get("fileKeys") == null ? List.of() : body.get("fileKeys");
        LocalLibraryService.ReattachResult result = library.reattach(party.id().value(), keys);
        worker.notifyCatalogChanged(party.id().value(), true);
        return Response.ok(Map.of(
                "matched", result.matched(),
                "missing", result.missing(),
                "unknownFileKeys", result.unknownFileKeys(),
                "tracks", fileKeyToId(party.id().value()))).build();
    }

    /**
     * Queues fingerprints for AcoustID (design D5). Answers at once with 202; results arrive as
     * {@code local-catalog-updated}. Without an API key nothing is looked up.
     */
    @POST
    @Path("/fingerprints")
    @HostOnly
    public Response fingerprints(List<FingerprintItem> items) {
        Party party = localParty();
        if (items == null || items.size() > MAX_BATCH) {
            return Response.status(Response.Status.BAD_REQUEST).build();
        }
        Map<UUID, FingerprintItem> byId = new LinkedHashMap<>();
        for (FingerprintItem item : items) {
            try {
                if (item != null && item.fingerprint() != null && !item.fingerprint().isBlank()) {
                    byId.put(UUID.fromString(item.trackId()), item);
                }
            } catch (IllegalArgumentException ignored) {
                // unknown id format: skip
            }
        }
        if (!acoustId.isConfigured()) {
            library.markFingerprintSkipped(party.id().value(), byId.keySet());
            return Response.accepted(Map.of("queued", 0, "configured", false)).build();
        }
        List<LocalTrack> pending = library.pending(party.id().value(), byId.keySet());
        for (LocalTrack t : pending) {
            FingerprintItem item = byId.get(t.id);
            int duration = item.durationSeconds() != null ? item.durationSeconds()
                    : t.durationMs != null ? t.durationMs / 1000 : 0;
            worker.submit(new LocalRecognitionWorker.Job(party.id().value(), t.id, item.fingerprint(), duration, t.album));
        }
        return Response.accepted(Map.of("queued", pending.size(), "configured", true)).build();
    }

    /** Progress counters for the setup page and whether fingerprint recognition is set up. */
    @GET
    @Path("/status")
    @HostOnly
    public Response status() {
        Party party = localParty();
        Map<String, Object> body = new HashMap<>(library.counts(party.id().value()));
        body.put("acoustidConfigured", acoustId.isConfigured());
        body.put("maxTracks", LocalLibraryService.MAX_TRACKS);
        body.put("playerReady", party.isLocalPlayerReady());
        return Response.ok(body).build();
    }

    /** The host's song list with the reason a song is hidden from guests (design D7). */
    @GET
    @Path("/tracks")
    @HostOnly
    public Response list() {
        Party party = localParty();
        List<Map<String, Object>> tracks = library.all(party.id().value()).stream()
                .map(t -> hostView(party, t)).toList();
        return Response.ok(Map.of("tracks", tracks)).build();
    }

    /** Host correction of artist, title and album; applies to this party only (design D9). */
    @PATCH
    @Path("/tracks/{trackId}")
    @HostOnly
    public Response correct(@PathParam("trackId") String trackId, Map<String, String> body) {
        Party party = localParty();
        UUID id;
        try {
            id = UUID.fromString(trackId);
        } catch (IllegalArgumentException e) {
            return Response.status(Response.Status.NOT_FOUND).build();
        }
        Map<String, String> values = body == null ? Map.of() : body;
        return library.correct(party.id().value(), id, values.get("artist"), values.get("title"), values.get("album"))
                .map(t -> {
                    worker.notifyCatalogChanged(party.id().value(), true);
                    return Response.ok(hostView(party, t)).build();
                })
                .orElse(Response.status(Response.Status.NOT_FOUND).build());
    }

    /** The embedded cover thumbnail; public like the rest of the guest-visible song data. */
    @GET
    @Path("/tracks/{trackId}/cover")
    @Produces("image/jpeg")
    public Response cover(@PathParam("trackId") String trackId) {
        try {
            LocalTrack t = LocalTrack.find("id = ?1 AND partyId = ?2", UUID.fromString(trackId), partyId).firstResult();
            if (t == null || t.coverThumb == null) {
                return Response.status(Response.Status.NOT_FOUND).build();
            }
            CacheControl cache = new CacheControl();
            cache.setMaxAge(86400);
            return Response.ok(t.coverThumb, "image/jpeg").cacheControl(cache).build();
        } catch (IllegalArgumentException e) {
            return Response.status(Response.Status.NOT_FOUND).build();
        }
    }

    /**
     * The TV clicked "Party starten" (or reattached the folder): audio is unlocked, so the party
     * has a playback device again (design D12). Returns what to play and from where.
     */
    @POST
    @Path("/player/ready")
    @HostOnly
    public Response playerReady() {
        Party party = localParty();
        party.setLocalPlayerReady(true);
        eventBus.emit(new LoginEvent("device-updated", Instant.now(),
                Map.of("source", "web", "partyId", party.id().value())));
        Map<String, Object> body = new HashMap<>();
        body.put("ready", true);
        body.put("current", provider.resumeState(party));
        return Response.ok(body).build();
    }

    /** The TV could not decode a file: hide it and move on to the next song (design D11). */
    @POST
    @Path("/playback/failed")
    @HostOnly
    public Response playbackFailed(Map<String, String> body) {
        Party party = localParty();
        try {
            library.markFailed(party.id().value(), UUID.fromString(body.get("trackId")));
        } catch (RuntimeException e) {
            return Response.status(Response.Status.BAD_REQUEST).build();
        }
        Response next = provider.playNextAndRemove(party);
        eventBus.emit(new LoginEvent("track-changed", Instant.now(),
                Map.of("source", "web", "partyId", party.id().value())));
        worker.notifyCatalogChanged(party.id().value(), true);
        return next;
    }

    private Party localParty() {
        Party party = partyRegistry.findById(partyId)
                .orElseThrow(() -> new WebApplicationException(Response.Status.NOT_FOUND));
        if (party.providerKind() != ProviderKind.LOCAL) {
            throw new WebApplicationException(Response.status(Response.Status.CONFLICT)
                    .entity(Map.of("error", "Diese Party nutzt keinen lokalen Ordner.")).build());
        }
        return party;
    }

    private Map<String, String> fileKeyToId(String partyId) {
        Map<String, String> map = new HashMap<>();
        for (LocalTrack t : library.all(partyId)) {
            map.put(t.fileKey, t.id.toString());
        }
        return map;
    }

    private static Map<String, Object> hostView(Party party, LocalTrack t) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", t.id.toString());
        m.put("fileKey", t.fileKey);
        m.put("artist", t.artist);
        m.put("title", t.title);
        m.put("album", t.album);
        m.put("source", t.source.name());
        m.put("status", t.status.name());
        m.put("fingerprintState", t.fingerprintState.name());
        m.put("coverUrl", LocalMusicProvider.coverUrl(party, t));
        return m;
    }
}
