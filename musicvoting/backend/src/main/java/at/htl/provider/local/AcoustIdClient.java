package at.htl.provider.local;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;

/**
 * Looks up Chromaprint fingerprints at AcoustID (design D5). The API key lives only in the
 * backend (env {@code ACOUSTID_API_KEY}); browsers send fingerprints here instead of calling
 * AcoustID themselves, so the key stays private and the rate limit is shared.
 */
@ApplicationScoped
public class AcoustIdClient {

    private static final Logger LOG = Logger.getLogger(AcoustIdClient.class);
    private static final String LOOKUP_URL = "https://api.acoustid.org/v2/lookup";

    /** A recognised recording. {@code album} and the MusicBrainz ids may be null. */
    public record Match(String artist, String title, String album, String recordingId, String releaseGroupId) {
    }

    @ConfigProperty(name = "acoustid.api-key")
    Optional<String> apiKey;

    @ConfigProperty(name = "acoustid.user-agent", defaultValue = "MusicVoting/1.0 (HTL Leonding school project)")
    String userAgent;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ObjectMapper mapper = new ObjectMapper();
    private final AcoustIdRateLimiter limiter = new AcoustIdRateLimiter(3);

    /** False without an API key: recognition then stays with tags and file names. */
    public boolean isConfigured() {
        return apiKey.map(k -> !k.isBlank()).orElse(false);
    }

    /**
     * Looks up one fingerprint. Blocks for the shared rate limit.
     *
     * @param albumHint the album from the file's tags, used to pick between several releases
     * @return the best match, or empty when AcoustID knows none
     * @throws Exception on network or API errors (the caller keeps the file pending)
     */
    public Optional<Match> lookup(String fingerprint, int durationSeconds, String albumHint) throws Exception {
        if (!isConfigured()) {
            return Optional.empty();
        }
        // With album data requested, AcoustID drops title and artists for recordings without a
        // known release (live check 2026-11-30, "Monkeys Spinning Monkeys"). So ask with album
        // data first and, if the names are missing, once more for the recording alone.
        Optional<Match> withAlbum = parseBestMatch(request(fingerprint, durationSeconds, "recordings releasegroups"),
                durationSeconds, albumHint);
        if (withAlbum.isPresent()) {
            return withAlbum;
        }
        return parseBestMatch(request(fingerprint, durationSeconds, "recordings"), durationSeconds, albumHint);
    }

    /** One rate-limited lookup; throws on HTTP or API errors so the track stays pending. */
    private JsonNode request(String fingerprint, int durationSeconds, String meta) throws Exception {
        limiter.acquire();
        String form = "client=" + enc(apiKey.get().trim())
                + "&meta=" + enc(meta)
                + "&duration=" + durationSeconds
                + "&fingerprint=" + enc(fingerprint)
                + "&format=json";
        HttpRequest request = HttpRequest.newBuilder(URI.create(LOOKUP_URL))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("User-Agent", userAgent)
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("AcoustID lookup failed with HTTP " + response.statusCode());
        }
        JsonNode root = mapper.readTree(response.body());
        if (!"ok".equals(root.path("status").asText())) {
            // An API error (e.g. invalid key) is not "no match": throwing keeps the track pending
            // and nothing is cached, so it is looked up again once the problem is fixed.
            throw new IllegalStateException("AcoustID error: " + root.path("error").path("message").asText("unknown"));
        }
        return root;
    }

    /**
     * Picks the recording to use from a lookup response: the result with the highest score, and
     * within it the recording whose duration is closest to the file; a release group whose title
     * matches the album tag wins over the first one (design D5 step 3).
     */
    static Optional<Match> parseBestMatch(JsonNode root, int durationSeconds, String albumHint) {
        if (root == null || !"ok".equals(root.path("status").asText())) {
            LOG.debugf("AcoustID returned status %s", root == null ? null : root.path("status").asText());
            return Optional.empty();
        }
        JsonNode bestResult = null;
        for (JsonNode result : root.path("results")) {
            if (!result.path("recordings").isArray() || result.path("recordings").isEmpty()) {
                continue;
            }
            if (bestResult == null || result.path("score").asDouble() > bestResult.path("score").asDouble()) {
                bestResult = result;
            }
        }
        if (bestResult == null) {
            return Optional.empty();
        }
        JsonNode bestRecording = null;
        long bestDiff = Long.MAX_VALUE;
        for (JsonNode recording : bestResult.path("recordings")) {
            if (recording.path("title").asText("").isBlank() || !recording.path("artists").isArray()) {
                continue;
            }
            long diff = recording.has("duration")
                    ? Math.abs(recording.path("duration").asLong() - durationSeconds)
                    : Long.MAX_VALUE - 1;
            if (bestRecording == null || diff < bestDiff) {
                bestRecording = recording;
                bestDiff = diff;
            }
        }
        if (bestRecording == null) {
            return Optional.empty();
        }
        StringBuilder artist = new StringBuilder();
        for (JsonNode a : bestRecording.path("artists")) {
            artist.append(a.path("name").asText(""));
            artist.append(a.path("joinphrase").asText(""));
        }
        JsonNode releaseGroup = null;
        String hint = albumHint == null ? "" : albumHint.trim().toLowerCase(Locale.ROOT);
        for (JsonNode rg : bestRecording.path("releasegroups")) {
            if (releaseGroup == null) {
                releaseGroup = rg;
            }
            if (!hint.isEmpty() && rg.path("title").asText("").toLowerCase(Locale.ROOT).equals(hint)) {
                releaseGroup = rg;
                break;
            }
        }
        String artistName = artist.toString().trim();
        if (artistName.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Match(
                artistName,
                bestRecording.path("title").asText(),
                releaseGroup == null ? null : releaseGroup.path("title").asText(null),
                bestRecording.path("id").asText(null),
                releaseGroup == null ? null : releaseGroup.path("id").asText(null)));
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
