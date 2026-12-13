package at.htl.provider;

import at.htl.domain.Party;
import at.htl.provider.local.LocalMusicProvider;
import at.htl.provider.spotify.SpotifyMusicProvider;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** Picks the {@link MusicProvider} of a party, based on the provider chosen at creation. */
@ApplicationScoped
public class MusicProviderFactory {

    @Inject
    SpotifyMusicProvider spotifyMusicProvider;

    @Inject
    LocalMusicProvider localMusicProvider;

    /** @throws UnsupportedOperationException for YouTube parties, which are not implemented yet */
    public MusicProvider forParty(Party party) {
        return switch (party.providerKind()) {
            case SPOTIFY -> spotifyMusicProvider;
            case LOCAL -> localMusicProvider;
            case YOUTUBE -> throw new UnsupportedOperationException(
                    "YouTube provider is not yet implemented — see the 'add-youtube-provider' change proposal"
            );
        };
    }
}
