package at.htl.provider.local;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** AcoustID allows 3 requests per second for the shared key (local-library spec, rate limit). */
class AcoustIdRateLimiterTest {

    @Test
    void tenRequestsTakeAtLeastThreeSeconds() throws Exception {
        AcoustIdRateLimiter limiter = new AcoustIdRateLimiter(3);
        long start = System.nanoTime();
        for (int i = 0; i < 10; i++) {
            limiter.acquire();
        }
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        // 10 slots at 1/3 s: the 10th starts after 9 intervals = 3000 ms
        assertTrue(elapsedMs >= 2990, "elapsed " + elapsedMs + " ms");
    }

    @Test
    void concurrentCallersShareTheLimit() throws Exception {
        AcoustIdRateLimiter limiter = new AcoustIdRateLimiter(3);
        long start = System.nanoTime();
        Thread[] threads = new Thread[2];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                try {
                    for (int i = 0; i < 4; i++) {
                        limiter.acquire();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            threads[t].start();
        }
        for (Thread t : threads) {
            t.join();
        }
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        // 8 requests from two "parties" together: 7 intervals = 2333 ms
        assertTrue(elapsedMs >= 2320, "elapsed " + elapsedMs + " ms");
    }
}
