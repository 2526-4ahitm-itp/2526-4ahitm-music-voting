package at.htl.endpoints;

import java.time.Instant;
import java.util.Map;

/**
 * One server-sent event, e.g. {@code queue-updated}, {@code track-changed} or {@code party-ended}.
 * The name is historical (first used for the Spotify login); {@code payload} carries the
 * {@code partyId}, so clients only react to events of their own party.
 */
public record LoginEvent(String type, Instant timestamp, Map<String, String> payload) {
}
