package at.htl.provider.local;

import at.htl.endpoints.LoginEvent;
import at.htl.endpoints.LoginEventBus;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runs AcoustID lookups in the background, one at a time for all parties, so search, setup and
 * playback never wait for them (design D5). Every processed file pushes a
 * {@code local-catalog-updated} SSE event (at most one per second and party).
 */
@ApplicationScoped
public class LocalRecognitionWorker {

    private static final Logger LOG = Logger.getLogger(LocalRecognitionWorker.class);
    private static final long EVENT_THROTTLE_MS = 1000;

    /** One fingerprint to look up. */
    public record Job(String partyId, UUID trackId, String fingerprint, int durationSeconds, String albumHint) {
    }

    @Inject
    AcoustIdClient acoustId;

    @Inject
    LocalLibraryService library;

    @Inject
    LoginEventBus eventBus;

    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "acoustid-worker");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, Long> lastEvent = new ConcurrentHashMap<>();

    /** Queues a job; returns immediately. */
    public void submit(Job job) {
        executor.submit(() -> {
            try {
                process(job);
            } catch (Exception e) {
                // The track stays PENDING; the TV sends it again on its next scan.
                LOG.warnf("AcoustID lookup failed for track %s: %s", job.trackId(), e.getMessage());
            }
        });
    }

    /** Looks up one fingerprint and stores the result. Synchronous, used by the queue and by tests. */
    void process(Job job) throws Exception {
        AcoustIdClient.Match match = acoustId.lookup(job.fingerprint(), job.durationSeconds(), job.albumHint())
                .orElse(null);
        library.applyFingerprintResult(job.trackId(), match);
        notifyCatalogChanged(job.partyId(), false);
    }

    /**
     * Sends {@code local-catalog-updated} to the party's clients so open searches and the host's
     * song list refresh. Throttled unless {@code force}.
     */
    public void notifyCatalogChanged(String partyId, boolean force) {
        long now = System.currentTimeMillis();
        Long last = lastEvent.get(partyId);
        if (!force && last != null && now - last < EVENT_THROTTLE_MS) {
            return;
        }
        lastEvent.put(partyId, now);
        eventBus.emit(new LoginEvent("local-catalog-updated", Instant.now(),
                Map.of("source", "web", "partyId", partyId)));
    }

    /** Stops the background AcoustID lookups when the application shuts down. */
    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }
}
