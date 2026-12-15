package at.htl.provider.local;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Choice of the album whose cover is shown, without network access. */
class CoverArtClientTest {

    /** Answers from a fixed list and remembers which albums were asked for. */
    private static class FakeArchive extends CoverArtClient {
        final List<String> asked = new ArrayList<>();
        private final List<String> withCover;
        private final boolean offline;

        FakeArchive(List<String> withCover, boolean offline) {
            this.withCover = withCover;
            this.offline = offline;
        }

        @Override
        boolean hasCover(String id) throws Exception {
            asked.add(id);
            if (offline) {
                throw new IOException("offline");
            }
            return withCover.contains(id);
        }
    }

    @Test
    void skipsAlbumsWithoutCover() {
        FakeArchive archive = new FakeArchive(List.of("b", "c"), false);
        assertEquals("b", archive.firstWithCover(List.of("a", "b", "c")));
        assertEquals(List.of("a", "b"), archive.asked);
    }

    @Test
    void asksForAtMostThreeAlbums() {
        FakeArchive archive = new FakeArchive(List.of("d"), false);
        assertNull(archive.firstWithCover(List.of("a", "b", "c", "d")));
        assertEquals(CoverArtClient.MAX_CHECKS, archive.asked.size());
    }

    @Test
    void usesTheBestAlbumWhenTheArchiveIsUnreachable() {
        assertEquals("a", new FakeArchive(List.of(), true).firstWithCover(List.of("a", "b")));
        assertNull(new FakeArchive(List.of(), true).firstWithCover(List.of()));
    }
}
