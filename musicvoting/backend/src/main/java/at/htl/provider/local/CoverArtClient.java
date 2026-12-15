package at.htl.provider.local;

import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

/**
 * Checks which album has a cover at the Cover Art Archive. Many samplers and singles have none;
 * without the check guests would see a broken image although another release has one.
 */
@ApplicationScoped
public class CoverArtClient {

    private static final Logger LOG = Logger.getLogger(CoverArtClient.class);

    /** Only the best releases are checked, so one song costs at most this many requests. */
    static final int MAX_CHECKS = 3;

    // No redirects: the archive answers 307 when a cover exists, the image itself is not needed.
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();

    /** Address of the 250 px front cover of a MusicBrainz release group. */
    public static String frontCoverUrl(String releaseGroupId) {
        return "https://coverartarchive.org/release-group/" + releaseGroupId + "/front-250";
    }

    /**
     * The first of the given release groups that has a cover.
     *
     * @param releaseGroupIds best first
     * @return null when none of the checked ones has a cover; the first one if the archive cannot
     *         be asked, because the browser may still reach it
     */
    public String firstWithCover(List<String> releaseGroupIds) {
        try {
            for (String id : releaseGroupIds.stream().limit(MAX_CHECKS).toList()) {
                if (hasCover(id)) {
                    return id;
                }
            }
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            LOG.debugf("Cover Art Archive not reachable: %s", e.getMessage());
        }
        return releaseGroupIds.isEmpty() ? null : releaseGroupIds.get(0);
    }

    /** One HEAD request; throws on server errors, which say nothing about the cover. */
    boolean hasCover(String releaseGroupId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(frontCoverUrl(releaseGroupId)))
                .timeout(Duration.ofSeconds(10))
                .method("HEAD", HttpRequest.BodyPublishers.noBody())
                .build();
        int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        if (status >= 500 || status == 429) {
            throw new IllegalStateException("HTTP " + status);
        }
        return status < 400;
    }
}
