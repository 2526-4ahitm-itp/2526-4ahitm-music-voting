package at.htl.provider.local;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Artist keys used by the blocklist of local parties (design D14). */
class LocalArtistNamesTest {

    @Test
    void normalizesCaseAccentsAndSpaces() {
        assertEquals("helene fischer", LocalLibraryService.normalizeArtist("  Hélène   FISCHER "));
        assertEquals("", LocalLibraryService.normalizeArtist(null));
    }

    @Test
    void splitsFeaturedArtistsAndKeepsTheWholeName() {
        assertEquals(List.of("Helene Fischer feat. Kerstin Ott", "Helene Fischer", "Kerstin Ott"),
                LocalLibraryService.splitArtists("Helene Fischer feat. Kerstin Ott"));
        assertEquals(List.of("Simon & Garfunkel", "Simon", "Garfunkel"),
                LocalLibraryService.splitArtists("Simon & Garfunkel"));
        assertTrue(LocalLibraryService.splitArtists(" ").isEmpty());
    }

    @Test
    void artistKeysContainEveryArtist() {
        assertTrue(LocalLibraryService.artistKeys("Hélène Fischer ft. Kerstin Ott")
                .containsAll(List.of("local-artist:helene fischer", "local-artist:kerstin ott")));
    }
}
