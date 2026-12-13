package at.htl.endpoints;

import at.htl.domain.Party;
import at.htl.domain.PartyRegistry;
import at.htl.provider.spotify.SpotifyCredentials;
import at.htl.provider.spotify.SpotifyMusicProvider;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;

/**
 * The host's Spotify connection of a party ({@code /api/party/{partyId}/spotify}): login link,
 * login status, access token and the TV player's device id.
 */
@Path("/party/{partyId}/spotify")
@Produces(MediaType.APPLICATION_JSON)
public class SpotifyTokenResource {

    @PathParam("partyId")
    String partyId;

    @Inject
    PartyRegistry partyRegistry;

    @Inject
    SpotifyMusicProvider spotifyMusicProvider;

    @Inject
    LoginEventBus loginEventBus;

    @ConfigProperty(name = "spotify.client.id")
    String clientId;

    @ConfigProperty(name = "spotify.redirect.uri")
    String redirectUri;

    @ConfigProperty(name = "spotify.ios.redirect.uri", defaultValue = "musicvotingapp://callback")
    String iosRedirectUri;

    private Party resolveParty() {
        return partyRegistry.findById(partyId)
                .orElseThrow(() -> new WebApplicationException(Response.Status.NOT_FOUND));
    }

    private SpotifyCredentials credentials() {
        return resolveParty().getSpotifyCredentials();
    }

    /**
     * The host's Spotify access token for the TV player's Web Playback SDK. Host-only: anyone
     * else could control the host's Spotify account with it (host spec "Spotify Player
     * Endpoints Require the Host PIN").
     */
    @GET
    @Path("/token")
    @HostOnly
    public String getToken() {
        // Re-mint the access token from the (possibly just-restored) refresh token if needed,
        // so the player gets a working token even right after a backend restart.
        return spotifyMusicProvider.getValidAccessToken(resolveParty());
    }

    /** Host only: the host's own Spotify playlists, for choosing the default playlist. */
    @GET
    @Path("/playlists")
    @HostOnly
    public Response playlists() {
        Party party = resolveParty();
        return Response.ok(Map.of("playlists", spotifyMusicProvider.listHostPlaylists(party))).build();
    }

    /**
     * Whether the host is logged in to Spotify. For iOS the login only counts on the device that
     * did it ({@code X-Install-Id} must match), so another iPhone does not look logged in.
     */
    @GET
    @Path("/status")
    public Map<String, Boolean> status(
            @QueryParam("source") @DefaultValue("web") String source,
            @HeaderParam("X-Install-Id") String installId
    ) {
        SpotifyCredentials creds = credentials();
        String token = creds.getToken();
        String refreshToken = creds.getRefreshToken();
        // A stored refresh token (e.g. reloaded after a restart) counts as logged in — the access
        // token is re-minted from it on the next /token call.
        boolean tokenAvailable = (token != null && !token.isBlank())
                || (refreshToken != null && !refreshToken.isBlank());
        boolean iosSource = "ios".equalsIgnoreCase(source);

        boolean loggedIn;
        if (iosSource) {
            String storedInstallId = creds.getIosInstallationId();
            boolean installMatches = installId != null
                    && !installId.isBlank()
                    && installId.equals(storedInstallId);
            loggedIn = tokenAvailable && installMatches;
        } else {
            loggedIn = tokenAvailable;
        }

        return Map.of("loggedIn", loggedIn);
    }

    /** Host only: the registered device id of the TV player, 404 if none is registered yet. */
    @GET
    @Path("/deviceId")
    @HostOnly
    @Produces(MediaType.TEXT_PLAIN)
    public Response getDeviceId() {
        String deviceId = credentials().getDeviceId();
        if (deviceId == null || deviceId.isBlank()) {
            return Response.status(Response.Status.NOT_FOUND).entity("").build();
        }
        return Response.ok(deviceId).build();
    }

    /**
     * Registers the TV player as playback device. Host-only, so a guest cannot point playback
     * at a wrong device and stop the music.
     */
    @PUT
    @Path("/deviceId")
    @HostOnly
    @Consumes(MediaType.TEXT_PLAIN)
    public Response setDeviceId(String deviceId) {
        if (deviceId == null || deviceId.isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "Device ID darf nicht leer sein"))
                    .type(MediaType.APPLICATION_JSON)
                    .build();
        }
        String normalizedDeviceId = deviceId.trim();
        Party party = resolveParty();
        party.getSpotifyCredentials().setDeviceId(normalizedDeviceId);
        spotifyMusicProvider.restoreCurrentTrackOnDevice(party, normalizedDeviceId);
        loginEventBus.emit(new LoginEvent(
                "track-changed",
                Instant.now(),
                Map.of("source", "web", "partyId", party.id().value())
        ));
        return Response.ok(Map.of("status", "Device ID gesetzt")).build();
    }

    /**
     * Redirects to Spotify's login page. The {@code state} carries the source and party id
     * ({@code web:<partyId>} or {@code ios:<installationId>:<partyId>}), so the callback knows
     * which party the login belongs to and where to send the host back.
     */
    @GET
    @Path("/login")
    public Response login(
            @QueryParam("source") @DefaultValue("web") String source,
            @QueryParam("installationId") String installationId,
            @QueryParam("switchAccount") boolean switchAccount
    ) {
        String normalizedSource = "ios".equalsIgnoreCase(source) ? "ios" : "web";

        String state;
        if ("ios".equals(normalizedSource) && installationId != null && !installationId.isBlank()) {
            state = "ios:" + installationId.trim() + ":" + partyId;
        } else if ("ios".equals(normalizedSource)) {
            state = "ios::" + partyId;
        } else {
            state = "web:" + partyId;
        }

        String authorizationRedirectUri = "ios".equals(normalizedSource) ? iosRedirectUri : redirectUri;
        String scope = "streaming user-read-email user-read-private user-modify-playback-state user-read-playback-state playlist-read-private";
        String spotifyUri = "https://accounts.spotify.com/authorize" +
                "?response_type=code" +
                "&client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8) +
                "&scope=" + URLEncoder.encode(scope, StandardCharsets.UTF_8) +
                "&redirect_uri=" + URLEncoder.encode(authorizationRedirectUri, StandardCharsets.UTF_8) +
                "&state=" + URLEncoder.encode(state, StandardCharsets.UTF_8) +
                // After a rejected Free-account login the browser is still signed in to that
                // account; show_dialog lets the host pick a different one.
                (switchAccount ? "&show_dialog=true" : "");

        return Response.seeOther(java.net.URI.create(spotifyUri)).build();
    }
}
