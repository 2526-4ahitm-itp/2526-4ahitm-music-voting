package at.htl.domain;

import jakarta.enterprise.context.ApplicationScoped;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Running parties by id. The map is the fast path; when a party is missing after a backend
 * restart it is rebuilt from its {@link PartyEntity} row, so hosts and guests can reconnect.
 */
@ApplicationScoped
public class PartyRegistry {

    private final ConcurrentHashMap<PartyId, Party> parties = new ConcurrentHashMap<>();

    /** Memory only, without the database fallback; use {@link #findById} for requests. */
    public Optional<Party> find(PartyId id) {
        return Optional.ofNullable(parties.get(id));
    }

    // Like find(PartyId), but falls back to the DB if the backend was restarted.
    public Optional<Party> findById(String id) {
        Party existing = parties.get(PartyId.of(id));
        if (existing != null) return Optional.of(existing);
        return PartyEntity.findActiveById(id).map(this::findOrReconstruct);
    }

    /** The running party with this guest PIN (ended parties are not found). */
    public Optional<Party> findByPin(String pin) {
        return PartyEntity.findByPin(pin)
                .map(this::findOrReconstruct);
    }

    /** The running party with this host PIN, for the host joining from a second device. */
    public Optional<Party> findByHostPin(String hostPin) {
        return PartyEntity.findByHostPin(hostPin)
                .map(this::findOrReconstruct);
    }

    // If the backend restarted, the entity exists in the DB but not in the in-memory map.
    // Reconstruct a Party from the DB row so the host can reconnect without re-creating the party.
    private Party findOrReconstruct(PartyEntity entity) {
        PartyId id = PartyId.of(entity.id);
        Party existing = parties.get(id);
        if (existing != null) return existing;
        Party rebuilt = new Party(id, ProviderKind.valueOf(entity.providerKind), entity.pin, entity.hostPin);
        rebuilt.setDefaultPlaylistId(entity.defaultPlaylistId);
        // Restore the persisted refresh token so the host stays logged in across restarts; the
        // access token is then re-minted from it on the next Spotify call.
        if (rebuilt.providerKind() == ProviderKind.SPOTIFY && entity.spotifyRefreshToken != null) {
            rebuilt.getSpotifyCredentials().setRefreshToken(entity.spotifyRefreshToken);
        }
        parties.putIfAbsent(id, rebuilt);
        return parties.get(id);
    }

    /** @throws IllegalStateException if a party with the same id is already registered */
    public Party register(Party party) {
        Party existing = parties.putIfAbsent(party.id(), party);
        if (existing != null) {
            throw new IllegalStateException("Party with id " + party.id() + " already registered");
        }
        return party;
    }

    public Party remove(PartyId id) {
        return parties.remove(id);
    }
}
