package at.htl.endpoints;

import at.htl.domain.Party;
import at.htl.domain.PartyRegistry;
import at.htl.provider.spotify.SpotifyCredentials;
import at.htl.provider.spotify.SpotifyMusicProvider;
import at.htl.service.PartyService;
import at.htl.service.SpotifyApiErrors;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.mutiny.Multi;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.resteasy.reactive.RestStreamElementType;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;

/**
 * Endpoints Spotify and the clients call outside a party path ({@code /api/spotify}): the OAuth
 * callbacks after the host's login and the server-sent event stream.
 */
@Path("/spotify")
@Produces(MediaType.APPLICATION_JSON)
public class SpotifyCallbackResource {

    /** Query value of {@code error} on the redirect after a login with a non-Premium account. */
    static final String PREMIUM_REQUIRED_ERROR = "premium-required";

    @Inject
    PartyRegistry partyRegistry;

    @Inject
    SpotifyMusicProvider spotifyMusicProvider;

    @Inject
    LoginEventBus loginEventBus;

    @Inject
    PartyService partyService;

    @ConfigProperty(name = "spotify.client.id")
    String clientId;

    @ConfigProperty(name = "spotify.redirect.uri")
    String redirectUri;

    @ConfigProperty(name = "spotify.client.secret")
    String clientSecret;

    @ConfigProperty(name = "spotify.web.redirect.uri", defaultValue = "http://localhost:4200/host")
    String webRedirectUri;

    @ConfigProperty(name = "spotify.ios.redirect.uri", defaultValue = "musicvotingapp://callback")
    String iosRedirectUri;

    /**
     * Spotify redirects here after the host logged in on the web: exchanges {@code code} for
     * tokens, rejects non-Premium accounts and sends the host back to the web app.
     */
    @GET
    @Path("/callback")
    public Response callback(@QueryParam("code") String code, @QueryParam("state") String state) {
        try {
            String partyIdStr = parsePartyIdFromState(state);
            if (partyIdStr == null) {
                return Response.status(Response.Status.BAD_REQUEST)
                        .entity(Map.of("error", "Missing or invalid state parameter")).build();
            }

            Party party = partyRegistry.findById(partyIdStr)
                    .orElseThrow(() -> new WebApplicationException(Response.Status.NOT_FOUND));

            Map<String, String> tokenMap = exchangeAuthorizationCode(code, redirectUri);
            boolean iosSource = state != null && state.toLowerCase(Locale.ROOT).startsWith("ios:");

            // Free accounts can't play via the API: reject before storing anything, so the party
            // never looks logged in (provider spec "Spotify Provider Requires Premium Host Account").
            if (SpotifyMusicProvider.isKnownNonPremium(
                    spotifyMusicProvider.fetchAccountProduct(tokenMap.get("access_token")))) {
                return Response.seeOther(premiumRequiredRedirect(iosSource, partyIdStr)).build();
            }

            SpotifyCredentials creds = party.getSpotifyCredentials();
            creds.setToken(tokenMap.get("access_token"));
            if (tokenMap.get("refresh_token") != null) {
                creds.setRefreshToken(tokenMap.get("refresh_token"));
                partyService.persistSpotifyRefreshToken(party.id(), tokenMap.get("refresh_token"));
            }
            if (tokenMap.get("expires_in") != null) {
                int expiresIn = Integer.parseInt(String.valueOf(tokenMap.get("expires_in")));
                creds.setExpiresAt(Instant.now().plusSeconds(expiresIn - 60));
            }

            String installationId = null;
            if (iosSource) {
                String[] parts = state.split(":", 3);
                if (parts.length >= 2 && !parts[1].isBlank()) {
                    installationId = parts[1].trim();
                    creds.setIosInstallationId(installationId);
                }
            }

            if (iosSource) {
                loginEventBus.emit(new LoginEvent(
                        "login-success",
                        Instant.now(),
                        Map.of(
                                "source", "ios",
                                "installationId", installationId == null ? "" : installationId
                        )
                ));
                // Do NOT emit a web login-success for iOS logins. Emitting a web event causes the
                // web client to re-initialize its player and may transfer playback away from the
                // currently active device.
                String iosTarget = iosRedirectUri + (iosRedirectUri.contains("?") ? "&" : "?") + "success=1";
                return Response.seeOther(URI.create(iosTarget)).build();
            }

            loginEventBus.emit(new LoginEvent(
                    "login-success",
                    Instant.now(),
                    Map.of("source", "web")
            ));
            String target = webRedirectUri + (webRedirectUri.contains("?") ? "&" : "?")
                    + "partyId=" + URLEncoder.encode(partyIdStr, StandardCharsets.UTF_8);
            return Response.seeOther(URI.create(target)).build();

        } catch (Exception e) {
            if (e instanceof WebApplicationException webApplicationException) {
                return webApplicationException.getResponse();
            }
            return SpotifyApiErrors.unexpectedError("Die Spotify-Anmeldung", e);
        }
    }

    /**
     * Same as {@link #callback} for the iOS app, which receives the redirect itself and forwards
     * the code here; the login is bound to the app's {@code X-Install-Id}.
     */
    @GET
    @Path("/ios/callback")
    public Response iosCallback(
            @QueryParam("code") String code,
            @QueryParam("state") String state,
            @HeaderParam("X-Install-Id") String installId
    ) {
        try {
            if (code == null || code.isBlank()) {
                return Response.status(Response.Status.BAD_REQUEST)
                        .entity(Map.of("error", "Missing code"))
                        .type(MediaType.APPLICATION_JSON)
                        .build();
            }

            String installationId = null;
            String partyIdStr = null;
            if (state != null && state.toLowerCase(Locale.ROOT).startsWith("ios:")) {
                String[] parts = state.split(":", 3);
                if (parts.length >= 2 && !parts[1].isBlank()) {
                    installationId = parts[1].trim();
                }
                if (parts.length >= 3 && !parts[2].isBlank()) {
                    partyIdStr = parts[2].trim();
                }
            }

            if (installationId != null
                    && installId != null
                    && !installId.isBlank()
                    && !installationId.equals(installId.trim())) {
                return Response.status(Response.Status.BAD_REQUEST)
                        .entity(Map.of("error", "Installation ID mismatch"))
                        .type(MediaType.APPLICATION_JSON)
                        .build();
            }

            if (partyIdStr == null) {
                return Response.status(Response.Status.BAD_REQUEST)
                        .entity(Map.of("error", "Missing party ID in state"))
                        .type(MediaType.APPLICATION_JSON)
                        .build();
            }

            Party party = partyRegistry.findById(partyIdStr)
                    .orElseThrow(() -> new WebApplicationException(Response.Status.NOT_FOUND));

            Map<String, String> tokenMap = exchangeAuthorizationCode(code, iosRedirectUri);
            if (SpotifyMusicProvider.isKnownNonPremium(
                    spotifyMusicProvider.fetchAccountProduct(tokenMap.get("access_token")))) {
                return premiumRequiredResponse();
            }

            SpotifyCredentials creds = party.getSpotifyCredentials();
            creds.setToken(tokenMap.get("access_token"));
            if (tokenMap.get("refresh_token") != null) {
                creds.setRefreshToken(tokenMap.get("refresh_token"));
                partyService.persistSpotifyRefreshToken(party.id(), tokenMap.get("refresh_token"));
            }
            if (tokenMap.get("expires_in") != null) {
                int expiresIn = Integer.parseInt(String.valueOf(tokenMap.get("expires_in")));
                creds.setExpiresAt(Instant.now().plusSeconds(expiresIn - 60));
            }

            if (installationId != null && !installationId.isBlank()) {
                creds.setIosInstallationId(installationId);
            }

            loginEventBus.emit(new LoginEvent(
                    "login-success",
                    Instant.now(),
                    Map.of(
                            "source", "ios",
                            "installationId", installationId == null ? "" : installationId
                    )
            ));

            return Response.ok(Map.of("status", "ok")).build();
        } catch (Exception e) {
            if (e instanceof WebApplicationException webApplicationException) {
                return webApplicationException.getResponse();
            }
            return SpotifyApiErrors.unexpectedError("Die Spotify-Anmeldung", e);
        }
    }

    /**
     * The server-sent event stream. Web clients get the events of their {@code partyId}; iOS
     * clients additionally get login events of their own installation only.
     */
    @GET
    @Path("/events")
    @Produces(MediaType.SERVER_SENT_EVENTS)
    @RestStreamElementType(MediaType.APPLICATION_JSON)
    public Multi<LoginEvent> events(
            @QueryParam("source") @DefaultValue("web") String source,
            @QueryParam("installationId") String installationId,
            @QueryParam("partyId") String partyId
    ) {
        var stream = loginEventBus.stream();
        if ("ios".equalsIgnoreCase(source) && installationId != null && !installationId.isBlank()) {
            final String id = installationId;
            final String iosPartyId = partyId == null ? "" : partyId.trim();
            return stream.select().where(event ->
                    ("party-ended".equals(event.type())
                        && (iosPartyId.isBlank() || iosPartyId.equals(event.payload().get("partyId"))))
                    || ("ios".equalsIgnoreCase(event.payload().get("source"))
                            && id.equals(event.payload().get("installationId")))
                    || (("queue-updated".equals(event.type())
                        || "track-changed".equals(event.type())
                        || "vote-updated".equals(event.type())
                        || "progress".equals(event.type())
                        // the iOS search greys out blocked results and refreshes on a change
                        // (search spec "iOS Search Applies the Party Blocklist Like the Web")
                        || "blocklist-updated".equals(event.type())
                        // iOS guests in a local folder party refresh open searches
                        || "local-catalog-updated".equals(event.type()))
                        && !iosPartyId.isBlank()
                        && iosPartyId.equals(event.payload().get("partyId"))));
        }
        if ("web".equalsIgnoreCase(source)) {
            final String webPartyId = partyId == null ? "" : partyId.trim();
            return stream.select().where(event ->
                    ("party-ended".equals(event.type())
                        && (webPartyId.isBlank() || webPartyId.equals(event.payload().get("partyId"))))
                    || ("login-success".equals(event.type())
                        && "web".equalsIgnoreCase(event.payload().get("source")))
                    || (("queue-updated".equals(event.type())
                        || "track-changed".equals(event.type())
                        || "vote-updated".equals(event.type())
                        || "progress".equals(event.type())
                        || "blocklist-updated".equals(event.type())
                        // local folder parties: TV commands and catalogue changes
                        // (local-library spec "Local Songs Play on the TV with Unchanged Controls")
                        || "local-play".equals(event.type())
                        || "local-pause".equals(event.type())
                        || "local-resume".equals(event.type())
                        || "local-catalog-updated".equals(event.type())
                        || "device-updated".equals(event.type()))
                        && !webPartyId.isBlank()
                        && webPartyId.equals(event.payload().get("partyId"))));
        }
        return stream;
    }

    /**
     * Where a login with a non-Premium account is sent: the web setup step (which shows the
     * Premium hint and an account switch) or the iOS app's callback URL. Both carry
     * {@code error=premium-required}; no tokens have been stored at this point.
     */
    URI premiumRequiredRedirect(boolean iosSource, String partyId) {
        if (iosSource) {
            return URI.create(iosRedirectUri + (iosRedirectUri.contains("?") ? "&" : "?")
                    + "error=" + PREMIUM_REQUIRED_ERROR);
        }
        return URI.create(webRedirectUri + (webRedirectUri.contains("?") ? "&" : "?")
                + "partyId=" + URLEncoder.encode(partyId, StandardCharsets.UTF_8)
                + "&error=" + PREMIUM_REQUIRED_ERROR);
    }

    /** iOS code-exchange answer for a non-Premium account; the app maps the reason to its own text. */
    static Response premiumRequiredResponse() {
        return Response.status(Response.Status.FORBIDDEN)
                .entity(Map.of(
                        "error", SpotifyApiErrors.PREMIUM_REQUIRED_MESSAGE,
                        "reason", SpotifyApiErrors.PREMIUM_REQUIRED_REASON))
                .type(MediaType.APPLICATION_JSON)
                .build();
    }

    private String parsePartyIdFromState(String state) {
        if (state == null) return null;
        if (state.startsWith("web:")) {
            String[] parts = state.split(":", 2);
            return parts.length == 2 && !parts[1].isBlank() ? parts[1].trim() : null;
        }
        if (state.toLowerCase(Locale.ROOT).startsWith("ios:")) {
            String[] parts = state.split(":", 3);
            return parts.length == 3 && !parts[2].isBlank() ? parts[2].trim() : null;
        }
        return null;
    }

    private Map<String, String> exchangeAuthorizationCode(String code, String redirectUriToUse) throws Exception {
        String body = "grant_type=authorization_code" +
                "&code=" + URLEncoder.encode(code, StandardCharsets.UTF_8) +
                "&redirect_uri=" + URLEncoder.encode(redirectUriToUse, StandardCharsets.UTF_8) +
                "&client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8) +
                "&client_secret=" + URLEncoder.encode(clientSecret, StandardCharsets.UTF_8);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://accounts.spotify.com/api/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

        HttpResponse<String> response = HttpClient.newHttpClient()
                .send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw SpotifyApiErrors.asException(response, "Die Spotify-Anmeldung");
        }

        return new ObjectMapper().readValue(response.body(), Map.class);
    }
}
