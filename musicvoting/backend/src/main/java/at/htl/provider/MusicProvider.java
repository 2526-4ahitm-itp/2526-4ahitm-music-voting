package at.htl.provider;

import at.htl.domain.Party;
import jakarta.ws.rs.core.Response;

import java.util.List;
import java.util.Map;

/**
 * One music source of a party (Spotify or local folder). Endpoints never talk to Spotify or the
 * TV directly: they pick the provider via {@link MusicProviderFactory} and call these methods, so
 * both party types share the same REST API, queue and voting rules.
 *
 * Methods that return {@link jakarta.ws.rs.core.Response} build the HTTP answer themselves,
 * including the German error texts the clients show.
 */
public interface MusicProvider {

    /**
     * Searches tracks for a party.
     *
     * @param guest true for the web guest search: songs by a banned artist are removed and a
     *              {@code hiddenHint} is added (see search spec "Blocklisted Search Results
     *              Cannot Be Added"). False keeps every result, blocked ones only flagged.
     */
    Map<String, Object> searchTracks(Party party, String query, boolean guest);

    /** Metadata of one track by its provider-specific id. */
    Response getTrack(Party party, String id);

    /**
     * Starts the given track on the party's playback device right away, without touching the
     * queue. Fails with 400 when the party has no playback device yet.
     */
    Response play(Party party, String uri);

    /**
     * The queue in play order: the current song first, then guest songs by likes and time, then
     * auto-filled songs (playback spec "Empty Queue Behavior").
     */
    List<Map<String, Object>> getQueue(Party party);

    /**
     * Adds songs to the queue. Rejects a song that is already waiting with 409
     * ("Song ist schon in der Warteschlange.") and a blocklisted one with 403 ("Nicht erlaubt.");
     * the currently playing song may be added again.
     */
    Response addTracksToPlaylist(Party party, List<String> uris);

    /** Removes a waiting song from the queue; the currently playing song is never removed here. */
    Response removeTrack(Party party, String uri);

    /**
     * Advances to the next song: plays it and deletes the entry that was playing. Refills the
     * queue first if nothing is waiting; answers {@code status: "empty"} with
     * "Warteschlange ist leer" when even the refill yields nothing.
     */
    Response playNextAndRemove(Party party);

    /** Pauses the current song and remembers its position so a resume continues there. */
    Response pausePlayback(Party party);

    /** Continues the current song at the remembered position. */
    Response resumePlayback(Party party);

    /**
     * First Play of a party: starts the first queued song and marks it as current. Unlike
     * {@link #playNextAndRemove} nothing is deleted, because no song has played yet.
     */
    Response startFirstSongWithoutRemoving(Party party);

    /** The song playing now, with position and paused flag, for the player and dashboard. */
    Response getCurrentPlayback(Party party);

    /**
     * Likes a waiting song for this guest, or takes the like back if the guest already liked it
     * (one like per {@code deviceId} and song, voting spec).
     */
    Response toggleVote(Party party, String trackUri, String deviceId);

    /**
     * If the queue would otherwise empty out while a song is playing, top it up with one song
     * (default playlist / recommendations). No-op for providers without auto-refill support.
     */
    default void refillQueue(Party party) { }

    /**
     * Up to 10 songs to suggest when the empty search field gets the focus (search spec
     * "Focused Empty Search Field Shows Suggestions"). Same JSON shape as
     * {@link #searchTracks}; queued songs are left out and the blocklist applies like in the
     * search. Providers without suggestions return an empty list.
     *
     * @param guest true for the web guest page: songs by a banned artist are removed
     */
    default Map<String, Object> suggestTracks(Party party, boolean guest) {
        return Map.of("tracks", Map.of("items", List.of()));
    }

    /**
     * Artist search for the host's blocklist setup page. Each result is
     * {@code {id, name, imageUrl}}. Empty for providers without artist search.
     */
    default List<Map<String, Object>> searchArtists(Party party, String query) {
        return List.of();
    }

    /**
     * Like {@link #getQueue}, with a {@code hasVoted} flag per song for this guest's device, so
     * the guest page can show which songs the guest already liked.
     */
    default List<Map<String, Object>> getQueueForDevice(Party party, String deviceId) {
        return getQueue(party).stream().map(entry -> {
            java.util.Map<String, Object> copy = new java.util.HashMap<>(entry);
            copy.put("hasVoted", false);
            return copy;
        }).toList();
    }
}
