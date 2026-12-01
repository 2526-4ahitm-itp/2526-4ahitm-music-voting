package at.htl.provider.spotify;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Short per-party cache for Spotify suggestions (add-search-suggestions design D4). Many guests
 * tap into the search field at about the same time; without the cache each tap would run the
 * whole refill chain against Spotify again. Only the raw track list is cached: the queue filter
 * and the blocklist are applied on every request, so a song queued or blocked in the meantime
 * disappears at once.
 */
class SuggestionCache {

    /** How long one loaded list is reused. */
    static final Duration TTL = Duration.ofSeconds(60);

    private record Entry(Instant loadedAt, List<Map<String, Object>> tracks) { }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    /**
     * The cached tracks of the party, or the result of {@code loader} if there are none or they
     * are older than {@link #TTL}. An empty result is cached as well, so a party without any
     * source does not hit Spotify on every tap.
     */
    List<Map<String, Object>> get(String partyId, Instant now, Supplier<List<Map<String, Object>>> loader) {
        Entry entry = entries.get(partyId);
        if (entry != null && entry.loadedAt().plus(TTL).isAfter(now)) {
            return entry.tracks();
        }
        List<Map<String, Object>> tracks = List.copyOf(loader.get());
        entries.put(partyId, new Entry(now, tracks));
        return tracks;
    }
}
