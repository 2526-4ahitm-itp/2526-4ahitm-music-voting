package at.htl.provider.spotify;

import at.htl.domain.*;
import at.htl.service.BlocklistService;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Suggestions of Spotify parties (change add-search-suggestions, design D3/D4): which sources
 * are asked, the per-party cache, and the queue and blocklist filters on top of the cache.
 * No test calls Spotify: sources are stubs and the cache is filled directly.
 */
@QuarkusTest
class SpotifySuggestionsTest {

    @Inject
    SpotifyMusicProvider provider;

    @Inject
    BlocklistService blocklistService;

    // --- choosing URIs from the refill chain ---

    @Test
    void firstSourceWithEnoughSongs_isUsedAlone() {
        List<String> asked = new ArrayList<>();
        List<String> twelve = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            twelve.add("spotify:track:p" + i);
        }
        List<Supplier<List<String>>> sources = List.of(
                () -> { asked.add("playlist"); return twelve; },
                () -> { asked.add("similar"); return List.of("spotify:track:s1"); });

        List<String> uris = SpotifyMusicProvider.collectSuggestionUris(sources, Set.of(), 10);

        assertEquals(twelve.subList(0, 10), uris);
        assertEquals(List.of("playlist"), asked, "later sources cost Spotify calls and are skipped");
    }

    @Test
    void queuedSongsAreSkipped_andEmptySourcesFallThrough() {
        List<Supplier<List<String>>> sources = List.of(
                List::of,
                () -> List.of("spotify:track:queued", "spotify:track:a"),
                () -> { throw new IllegalStateException("Top-Charts 404"); },
                () -> List.of("spotify:track:a", "spotify:track:b"));

        List<String> uris = SpotifyMusicProvider.collectSuggestionUris(sources, Set.of("spotify:track:queued"), 10);

        assertEquals(List.of("spotify:track:a", "spotify:track:b"), uris, "no queued song, no song twice");
    }

    // --- cache ---

    @Test
    void cache_reusesTheListWithinTheTtl_andReloadsAfterIt() {
        SuggestionCache cache = new SuggestionCache();
        AtomicInteger loads = new AtomicInteger();
        Supplier<List<Map<String, Object>>> loader = () -> {
            loads.incrementAndGet();
            return List.of(track("spotify:track:a", "artist-a"));
        };
        Instant t0 = Instant.parse("2026-12-01T10:00:00Z");

        cache.get("party-1", t0, loader);
        cache.get("party-1", t0.plusSeconds(59), loader);
        assertEquals(1, loads.get(), "second tap within a minute asks the sources no more");

        cache.get("party-2", t0.plusSeconds(1), loader);
        assertEquals(2, loads.get(), "every party has its own list");

        cache.get("party-1", t0.plus(SuggestionCache.TTL), loader);
        assertEquals(3, loads.get(), "after the TTL the list is loaded again");
    }

    // --- suggestTracks on top of the cache ---

    @Test
    @TestTransaction
    void suggestTracks_filtersQueuedAndBannedSongs_andLeavesTheRefillMemoryAlone() {
        Party party = new Party(PartyId.newRandom(), ProviderKind.SPOTIFY, "00002", "90002");
        String partyId = party.id().value();
        persistParty(party);
        // A cached list, as if loaded a few seconds ago; no Spotify call happens in this test.
        provider.suggestionCache().get(partyId, Instant.now(), () -> List.of(
                track("spotify:track:a", "artist-a"),
                track("spotify:track:queued-later", "artist-b"),
                track("spotify:track:banned", "artist-banned")));
        // Queued after the cache was filled: must disappear at once (design D4).
        QueueEntry entry = new QueueEntry();
        entry.partyId = partyId;
        entry.trackUri = "spotify:track:queued-later";
        entry.trackName = "Queued";
        entry.artistName = "B";
        entry.addedAt = OffsetDateTime.now();
        entry.persist();
        blocklistService.add(partyId, BlocklistKind.ARTIST, "artist-banned", "Banned Artist", null);

        Map<String, Object> guest = provider.suggestTracks(party, true);
        assertEquals(List.of("spotify:track:a"), uris(guest));
        assertFalse(guest.containsKey("hiddenHint"), "no hint: the guest searched for nothing");

        Map<String, Object> host = provider.suggestTracks(party, false);
        assertEquals(List.of("spotify:track:a", "spotify:track:banned"), uris(host));
        assertEquals(List.of(false, true), items(host).stream().map(i -> i.get("blocked")).toList(),
                "the host sees the banned song greyed out");

        assertFalse(party.wasUsedForRefill("spotify:track:a"), "a suggestion is not an auto-fill");
    }

    // --- helpers ---

    private static void persistParty(Party party) {
        PartyEntity entity = new PartyEntity();
        entity.id = party.id().value();
        entity.providerKind = ProviderKind.SPOTIFY.name();
        entity.createdAt = OffsetDateTime.now();
        entity.pin = party.pin();
        entity.hostPin = party.hostPin();
        entity.persist();
    }

    /** Minimal Spotify track JSON as returned by {@code /v1/tracks}. */
    private static Map<String, Object> track(String uri, String artistId) {
        return Map.of("uri", uri, "id", uri.substring(uri.lastIndexOf(':') + 1), "name", uri,
                "artists", List.of(Map.of("id", artistId, "name", artistId)));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(Map<String, Object> json) {
        return (List<Map<String, Object>>) ((Map<String, Object>) json.get("tracks")).get("items");
    }

    private static List<Object> uris(Map<String, Object> json) {
        return items(json).stream().map(i -> i.get("uri")).toList();
    }
}
