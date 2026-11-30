package at.htl.provider.local;

/**
 * Spaces calls to AcoustID evenly. AcoustID allows 3 requests per second per API key; the key is
 * shared by all parties, so every lookup of every party goes through one instance of this
 * limiter (local-library spec "Every Song Is Identified by Audio Fingerprint in the Background").
 */
public class AcoustIdRateLimiter {

    private final long intervalNanos;
    private long nextSlotNanos;

    /** @param requestsPerSecond the maximum rate, e.g. 3 */
    public AcoustIdRateLimiter(double requestsPerSecond) {
        this.intervalNanos = (long) Math.ceil(1_000_000_000d / requestsPerSecond);
        this.nextSlotNanos = System.nanoTime();
    }

    /**
     * Blocks until the next free slot. Slots are handed out in call order, so concurrent callers
     * queue up behind each other instead of bursting.
     */
    public void acquire() throws InterruptedException {
        long waitNanos;
        synchronized (this) {
            long now = System.nanoTime();
            long slot = Math.max(now, nextSlotNanos);
            nextSlotNanos = slot + intervalNanos;
            waitNanos = slot - now;
        }
        if (waitNanos > 0) {
            Thread.sleep(waitNanos / 1_000_000, (int) (waitNanos % 1_000_000));
        }
    }
}
