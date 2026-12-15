package at.htl.provider.local;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Looks up Chromaprint fingerprints at AcoustID (design D5). The API key lives only in the
 * backend (env {@code ACOUSTID_API_KEY}); browsers send fingerprints here instead of calling
 * AcoustID themselves, so the key stays private and the rate limit is shared.
 */
@ApplicationScoped
public class AcoustIdClient {

    private static final Logger LOG = Logger.getLogger(AcoustIdClient.class);
    private static final String LOOKUP_URL = "https://api.acoustid.org/v2/lookup";

    /**
     * A recognised recording. {@code album} and the MusicBrainz ids may be null;
     * {@code releaseGroupId} is the release whose cover is shown, null without a cover.
     */
    public record Match(String artist, String title, String album, String recordingId, String releaseGroupId) {
    }

    /** Encoders and silence at the ends change the length by a few seconds. */
    private static final int SAME_SECONDS = 5;
    /** More than this and it is another recording (local-library spec). */
    private static final int SIMILAR_SECONDS = 30;
    private static final int TOO_DIFFERENT = 3;
    private static final Set<String> REGULAR_TYPES = Set.of("Album", "Single", "EP");

    @Inject
    CoverArtClient coverArt;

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
        // With album data requested, AcoustID drops title and artists of recordings without a known
        // release (live checks 2026-11-30 and 2026-12-15, where this hid "Adele - Hello" and a wrong
        // recording won). So ask once more without album data and fill in the missing names.
        JsonNode root = request(fingerprint, durationSeconds, "recordings releasegroups sources");
        if (hasUnnamedRecording(root)) {
            fillNames(root, request(fingerprint, durationSeconds, "recordings sources"));
        }
        JsonNode recording = bestRecording(root, durationSeconds);
        if (recording == null) {
            return Optional.empty();
        }
        List<JsonNode> groups = rankReleaseGroups(recording, albumHint);
        String coverGroup = coverArt.firstWithCover(groups.stream()
                .map(g -> g.path("id").asText("")).filter(id -> !id.isEmpty()).toList());
        return Optional.of(toMatch(recording, groups, coverGroup));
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

    /** True if a recording came without title or artist, see {@link #lookup}. */
    static boolean hasUnnamedRecording(JsonNode root) {
        for (JsonNode result : root.path("results")) {
            for (JsonNode recording : result.path("recordings")) {
                if (!isNamed(recording)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Copies title, artists and duration from {@code names} to the unnamed recordings with the same id. */
    static void fillNames(JsonNode root, JsonNode names) {
        Map<String, JsonNode> byId = new HashMap<>();
        for (JsonNode result : names.path("results")) {
            for (JsonNode recording : result.path("recordings")) {
                if (isNamed(recording)) {
                    byId.put(recording.path("id").asText(), recording);
                }
            }
        }
        for (JsonNode result : root.path("results")) {
            for (JsonNode recording : result.path("recordings")) {
                JsonNode named = byId.get(recording.path("id").asText());
                if (named != null && !isNamed(recording) && recording instanceof ObjectNode target) {
                    for (String field : List.of("title", "artists", "duration")) {
                        if (named.has(field)) {
                            target.set(field, named.get(field));
                        }
                    }
                }
            }
        }
    }

    private static boolean isNamed(JsonNode recording) {
        return !recording.path("title").asText("").isBlank() && !artistOf(recording).isEmpty();
    }

    /** "Helene Fischer feat. Kerstin Ott": all artists with their join phrases. */
    private static String artistOf(JsonNode recording) {
        StringBuilder artist = new StringBuilder();
        for (JsonNode a : recording.path("artists")) {
            artist.append(a.path("name").asText(""));
            artist.append(a.path("joinphrase").asText(""));
        }
        return artist.toString().trim();
    }

    /**
     * Picks the recording to use from a lookup response (change fingerprint-only-unknown-songs, D3).
     * AcoustID sometimes links unrelated songs to one fingerprint, so a recording of a clearly
     * different length is never used; among the fitting ones, most sources means most reliable.
     *
     * @return null when no recording fits: an unknown song is better than a wrong one
     */
    static JsonNode bestRecording(JsonNode root, int durationSeconds) {
        if (root == null || !"ok".equals(root.path("status").asText())) {
            return null;
        }
        List<JsonNode> results = new ArrayList<>();
        root.path("results").forEach(results::add);
        results.sort(Comparator.comparingDouble((JsonNode r) -> r.path("score").asDouble()).reversed());
        for (JsonNode result : results) {
            List<JsonNode> fitting = new ArrayList<>();
            for (JsonNode recording : result.path("recordings")) {
                if (isNamed(recording) && durationRank(recording, durationSeconds) < TOO_DIFFERENT) {
                    fitting.add(recording);
                }
            }
            Optional<JsonNode> best = fitting.stream().min(
                    Comparator.comparingInt((JsonNode r) -> durationRank(r, durationSeconds))
                            .thenComparing(r -> r.path("sources").asInt(1), Comparator.reverseOrder())
                            .thenComparingDouble(r -> Math.abs(r.path("duration").asDouble() - durationSeconds)));
            if (best.isPresent()) {
                return best.get();
            }
        }
        return null;
    }

    /** 0 = same length, 1 = similar, 2 = unknown, {@link #TOO_DIFFERENT} = another recording. */
    private static int durationRank(JsonNode recording, int durationSeconds) {
        if (!recording.has("duration") || durationSeconds <= 0) {
            return 2;
        }
        double diff = Math.abs(recording.path("duration").asDouble() - durationSeconds);
        return diff <= SAME_SECONDS ? 0 : diff <= SIMILAR_SECONDS ? 1 : TOO_DIFFERENT;
    }

    /**
     * Albums of a recording, best first (D4): the album from the file's tags, then regular releases
     * of the song's artist. AcoustID's own order often starts with a sampler.
     */
    static List<JsonNode> rankReleaseGroups(JsonNode recording, String albumHint) {
        String hint = albumHint == null ? "" : albumHint.trim();
        Set<String> artists = new HashSet<>();
        recording.path("artists").forEach(a -> artists.add(a.path("name").asText("").toLowerCase(Locale.ROOT)));
        List<JsonNode> groups = new ArrayList<>();
        recording.path("releasegroups").forEach(groups::add);
        // The sort is stable: equally good releases keep AcoustID's order.
        groups.sort(Comparator
                .comparingInt((JsonNode g) -> !hint.isEmpty() && g.path("title").asText("").equalsIgnoreCase(hint) ? 0 : 1)
                .thenComparingInt(g -> isByOneOf(g, artists) ? 0 : 1)
                .thenComparingInt(g -> g.path("secondarytypes").isEmpty() ? 0 : 1)
                .thenComparingInt(g -> REGULAR_TYPES.contains(g.path("type").asText("")) ? 0 : 1));
        return groups;
    }

    private static boolean isByOneOf(JsonNode releaseGroup, Set<String> artists) {
        for (JsonNode a : releaseGroup.path("artists")) {
            if (artists.contains(a.path("name").asText("").toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** Builds the match: album = best release, release group = the one whose cover is shown. */
    static Match toMatch(JsonNode recording, List<JsonNode> rankedGroups, String coverGroupId) {
        return new Match(
                artistOf(recording),
                recording.path("title").asText(),
                rankedGroups.isEmpty() ? null : rankedGroups.get(0).path("title").asText(null),
                recording.path("id").asText(null),
                coverGroupId);
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
