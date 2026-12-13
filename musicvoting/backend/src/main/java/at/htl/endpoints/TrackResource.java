package at.htl.endpoints;

import at.htl.domain.Party;
import at.htl.domain.PartyRegistry;
import at.htl.domain.ProviderKind;
import at.htl.provider.MusicProvider;
import at.htl.provider.MusicProviderFactory;
import at.htl.service.GuestAddRateLimiter;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;

/**
 * Queue and playback endpoints of a party ({@code /api/party/{partyId}/track}). They delegate to
 * the party's {@link MusicProvider} and publish SSE events ({@code queue-updated},
 * {@code track-changed}, {@code vote-updated}, {@code progress}) so all clients stay in sync.
 */
@Path("/party/{partyId}/track")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class TrackResource {

    @PathParam("partyId")
    String partyId;

    @Inject
    PartyRegistry partyRegistry;

    @Inject
    MusicProviderFactory providerFactory;

    @Inject
    LoginEventBus loginEventBus;

    @Inject
    GuestAddRateLimiter rateLimiter;

    /** Same check as {@link HostAuthFilter}, but a missing header just means "not the host". */
    private static boolean isHost(Party party, String authorization) {
        return authorization != null
                && authorization.startsWith("Bearer ")
                && party.hostPin().equals(authorization.substring("Bearer ".length()).trim());
    }

    private Party resolveParty() {
        return partyRegistry.findById(partyId)
                .orElseThrow(() -> new WebApplicationException(Response.Status.NOT_FOUND));
    }

    private MusicProvider provider(Party party) {
        return providerFactory.forParty(party);
    }

    /**
     * Track search. {@code audience=guest} is an explicit opt-in from the web guest page, not
     * derived from the host header: the frontend sends the host PIN from every page on the
     * host's device, so the header cannot tell the guest view from the host search. Without
     * the parameter the response is unchanged (host search, iOS app).
     */
    @GET
    @Path("/search")
    public Map<String, Object> search(@QueryParam("q") String q, @QueryParam("audience") String audience) {
        Party party = resolveParty();
        return provider(party).searchTracks(party, q, "guest".equalsIgnoreCase(audience));
    }

    /**
     * Suggestions for the focused, empty search field (search spec "Focused Empty Search Field
     * Shows Suggestions"). {@code audience=guest} works as for {@link #search}. A separate
     * endpoint instead of a blank {@code q}: iOS already uses the blank search for Top Charts
     * (design D1).
     */
    @GET
    @Path("/suggestions")
    public Map<String, Object> suggestions(@QueryParam("audience") String audience) {
        Party party = resolveParty();
        return provider(party).suggestTracks(party, "guest".equalsIgnoreCase(audience));
    }

    /** Metadata of one track. */
    @GET
    @Path("/{id}")
    public Response getTrack(@PathParam("id") String id) {
        Party party = resolveParty();
        return provider(party).getTrack(party, id);
    }

    /** Host only: plays {@code {uri}} right away without changing the queue. */
    @PUT
    @Path("/play")
    @HostOnly
    public Response play(Map<String, String> body) {
        if (body == null || !body.containsKey("uri")) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity("{\"error\":\"Missing uri\"}").build();
        }
        Party party = resolveParty();
        return provider(party).play(party, body.get("uri"));
    }

    /**
     * The queue; with a guest's {@code deviceId} each song also says whether this guest liked it.
     */
    @GET
    @Path("/queue")
    public Response getQueue(@QueryParam("deviceId") String deviceId) {
        Party party = resolveParty();
        List<Map<String, Object>> queue = (deviceId != null && !deviceId.isBlank())
                ? provider(party).getQueueForDevice(party, deviceId)
                : provider(party).getQueue(party);
        return Response.ok(Map.of("queue", queue)).build();
    }

    /**
     * Adds songs to the queue. Guests pass their persistent {@code deviceId} so the per-guest
     * limit of {@link GuestAddRateLimiter#MAX_ADDS} songs per minute applies (guest spec
     * "Guest Add Limit per Minute"); the host (valid host PIN) is exempt so the queue can be
     * filled before the party. Without a {@code deviceId} the request is not limited, so older
     * iOS versions keep working.
     */
    @POST
    @Path("/addToPlaylist")
    public Response addToPlaylist(List<String> uris,
                                  @QueryParam("deviceId") String deviceId,
                                  @HeaderParam("Authorization") String authorization) {
        if (uris == null || uris.isEmpty()) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity("{\"error\":\"No tracks provided\"}")
                    .build();
        }
        Party party = resolveParty();

        boolean limited = deviceId != null && !deviceId.isBlank() && !isHost(party, authorization);
        if (limited) {
            OptionalLong retryAfter = rateLimiter.check(party.id().value(), deviceId.trim(), uris.size());
            if (retryAfter.isPresent()) {
                return Response.status(429)
                        .header("Retry-After", retryAfter.getAsLong())
                        .type(MediaType.APPLICATION_JSON)
                        .entity(Map.of(
                                "error", GuestAddRateLimiter.MESSAGE,
                                "retryAfterSeconds", retryAfter.getAsLong()))
                        .build();
            }
        }

        Response response = provider(party).addTracksToPlaylist(party, uris);
        if (response.getStatus() >= 200 && response.getStatus() < 300) {
            if (limited) {
                // Only songs that were really added use up the guest's budget.
                rateLimiter.record(party.id().value(), deviceId.trim(), uris.size());
            }
            loginEventBus.emit(new LoginEvent(
                    "queue-updated",
                    Instant.now(),
                    Map.of(
                            "source", "web",
                            "partyId", party.id().value()
                    )
            ));
        }
        return response;
    }

    /** Host only: removes the waiting song {@code {uri}} and sends {@code queue-updated}. */
    @DELETE
    @Path("/remove")
    @HostOnly
    public Response removeFromPlaylist(Map<String, String> body) {
        if (body == null || !body.containsKey("uri") || body.get("uri") == null || body.get("uri").isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity("{\"error\":\"Missing uri\"}")
                    .build();
        }
        Party party = resolveParty();
        Response response = provider(party).removeTrack(party, body.get("uri"));
        if (response.getStatus() >= 200 && response.getStatus() < 300) {
            loginEventBus.emit(new LoginEvent(
                    "queue-updated",
                    Instant.now(),
                    Map.of("source", "web", "partyId", party.id().value())
            ));
        }
        return response;
    }

    /**
     * Published ~once per second by the /startpage player (the only client with
     * the Spotify Web Playback SDK). The position/duration are re-broadcast as a
     * "progress" event on the SSE bus so other clients of the party — notably the
     * host dashboard — can mirror the player's progress bar.
     */
    @POST
    @Path("/progress")
    public Response publishProgress(Map<String, Object> body) {
        Party party = resolveParty();
        long position = toLong(body == null ? null : body.get("position"));
        long duration = toLong(body == null ? null : body.get("duration"));
        boolean paused = body != null && Boolean.TRUE.equals(body.get("paused"));
        loginEventBus.emit(new LoginEvent(
                "progress",
                Instant.now(),
                Map.of(
                        "source", "web",
                        "partyId", party.id().value(),
                        "position", String.valueOf(position),
                        "duration", String.valueOf(duration),
                        "paused", String.valueOf(paused)
                )
        ));
        return Response.noContent().build();
    }

    private static long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text) {
            try {
                return (long) Double.parseDouble(text);
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }

    /**
     * Host only (TV player or skip button): advances to the next song and sends
     * {@code track-changed}.
     */
    @POST
    @Path("/next")
    @HostOnly
    public Response playNext() {
        Party party = resolveParty();
        Response response = provider(party).playNextAndRemove(party);
        if (response.getStatus() >= 200 && response.getStatus() < 300) {
            loginEventBus.emit(new LoginEvent(
                    "track-changed",
                    Instant.now(),
                    Map.of("source", "web", "partyId", party.id().value())
            ));
        }
        return response;
    }

    /**
     * Called by the player ~3 seconds before the current song ends: if the queue would otherwise
     * empty out, preloads one song from the default playlist so autoplay continues seamlessly.
     * No-op if a guest song is already queued (guest songs take precedence over auto-fill).
     */
    @POST
    @Path("/prepare-next")
    @HostOnly
    public Response prepareNext() {
        Party party = resolveParty();
        provider(party).refillQueue(party);
        return Response.noContent().build();
    }

    /** Host only: pauses the current song. */
    @POST
    @Path("/pause")
    @HostOnly
    public Response pause() {
        Party party = resolveParty();
        return provider(party).pausePlayback(party);
    }

    /** Host only: continues the current song where it was paused. */
    @POST
    @Path("/resume")
    @HostOnly
    public Response resume() {
        Party party = resolveParty();
        return provider(party).resumePlayback(party);
    }

    /**
     * Host only: the first Play of the party, starts the first queued song and sends
     * {@code track-changed}.
     */
    @POST
    @Path("/start")
    @HostOnly
    public Response startFromQueue() {
        Party party = resolveParty();
        Response response = provider(party).startFirstSongWithoutRemoving(party);
        if (response.getStatus() >= 200 && response.getStatus() < 300) {
            loginEventBus.emit(new LoginEvent(
                    "track-changed",
                    Instant.now(),
                    Map.of("source", "web", "partyId", party.id().value())
            ));
        }
        return response;
    }

    /**
     * The current song plus {@code deviceActive}: whether a playback device is ready (Spotify:
     * the TV registered its device id; local folder: the TV unlocked audio). The dashboard keeps
     * Play disabled while it is false.
     */
    @GET
    @Path("/current")
    @SuppressWarnings("unchecked")
    public Response current() {
        Party party = resolveParty();
        Response providerResponse = provider(party).getCurrentPlayback(party);

        boolean deviceActive;
        if (party.providerKind() == ProviderKind.SPOTIFY) {
            String deviceId = party.getSpotifyCredentials().getDeviceId();
            deviceActive = deviceId != null && !deviceId.isBlank();
        } else if (party.providerKind() == ProviderKind.LOCAL) {
            // The TV counts as a device only after its "Party starten" click (design D12).
            deviceActive = party.isLocalPlayerReady();
        } else {
            deviceActive = true;
        }

        if (providerResponse.getStatus() >= 200 && providerResponse.getStatus() < 300
                && providerResponse.getEntity() instanceof Map<?, ?> rawMap) {
            Map<String, Object> payload = new HashMap<>((Map<String, Object>) rawMap);
            payload.put("deviceActive", deviceActive);
            return Response.status(providerResponse.getStatus()).entity(payload).build();
        }

        return providerResponse;
    }

    /**
     * Likes or un-likes {@code {uri}} for {@code {deviceId}} and sends {@code vote-updated}, so
     * every client re-sorts its queue.
     */
    @POST
    @Path("/vote")
    public Response toggleVote(Map<String, String> body) {
        if (body == null || body.get("uri") == null || body.get("uri").isBlank()
                || body.get("deviceId") == null || body.get("deviceId").isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity("{\"error\":\"Missing uri or deviceId\"}").build();
        }
        Party party = resolveParty();
        Response response = provider(party).toggleVote(party, body.get("uri"), body.get("deviceId"));
        if (response.getStatus() >= 200 && response.getStatus() < 300) {
            loginEventBus.emit(new LoginEvent(
                    "vote-updated",
                    Instant.now(),
                    Map.of("source", "web", "partyId", party.id().value())
            ));
        }
        return response;
    }
}
