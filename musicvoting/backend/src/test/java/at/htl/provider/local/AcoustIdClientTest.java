package at.htl.provider.local;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Choice of the recording from an AcoustID lookup response (design D5 step 3). */
class AcoustIdClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String s) throws Exception {
        return MAPPER.readTree(s.replace('\'', '"'));
    }

    /** Recording and album choice together, without the cover check: the best album counts. */
    private static Optional<AcoustIdClient.Match> match(JsonNode root, int duration, String albumHint) {
        JsonNode recording = AcoustIdClient.bestRecording(root, duration);
        if (recording == null) {
            return Optional.empty();
        }
        List<JsonNode> groups = AcoustIdClient.rankReleaseGroups(recording, albumHint);
        return Optional.of(AcoustIdClient.toMatch(recording, groups,
                groups.isEmpty() ? null : groups.get(0).path("id").asText(null)));
    }

    @Test
    void namesMissingInTheAlbumAnswerAreFilledIn_soHelloWins() throws Exception {
        // shape of the live answers from 2026-12-15 for a 367 s file
        JsonNode withAlbums = json("""
            {'status':'ok','results':[{'score':0.96,'recordings':[
              {'id':'r-hello','sources':102},
              {'id':'r-ju','title':'Where Are Ü Now','duration':246,'sources':26,
               'artists':[{'name':'Jack Ü','joinphrase':' with '},{'name':'Justin Bieber'}]},
              {'id':'r-live','title':'Hello','sources':5,'artists':[{'name':'Adele'}]}]}]}
            """);
        JsonNode names = json("""
            {'status':'ok','results':[{'score':0.96,'recordings':[
              {'id':'r-hello','title':'Hello','duration':367,'sources':102,'artists':[{'name':'Adele'}]}]}]}
            """);
        assertTrue(AcoustIdClient.hasUnnamedRecording(withAlbums));
        AcoustIdClient.fillNames(withAlbums, names);
        assertFalse(AcoustIdClient.hasUnnamedRecording(withAlbums));
        AcoustIdClient.Match m = match(withAlbums, 367, null).orElseThrow();
        assertEquals("Adele", m.artist());
        assertEquals("Hello", m.title());
        assertEquals("r-hello", m.recordingId());
    }

    @Test
    void recordingOfAnotherLengthIsNoMatch() throws Exception {
        JsonNode root = json("""
            {'status':'ok','results':[{'score':0.96,'recordings':[
              {'id':'r','title':'Where Are Ü Now','duration':246,'artists':[{'name':'Jack Ü'}]}]}]}
            """);
        assertTrue(match(root, 367, null).isEmpty());
        assertTrue(match(root, 276, null).isPresent(), "30 s are still accepted");
        assertTrue(match(root, 277, null).isEmpty());
    }

    @Test
    void mostSourcesWinAmongRecordingsOfTheSameLength() throws Exception {
        JsonNode root = json("""
            {'status':'ok','results':[{'score':0.97,'recordings':[
              {'id':'r-few','title':'Taylor Swift','duration':237,'sources':2,'artists':[{'name':'The Ill-Fitting Garibaldis'}]},
              {'id':'r-many','title':'Love Story','duration':235.266,'sources':2147,'artists':[{'name':'Taylor Swift'}]}]}]}
            """);
        assertEquals("r-many", match(root, 237, null).orElseThrow().recordingId());
    }

    @Test
    void ownAlbumWinsOverSamplersAndCompilations() throws Exception {
        JsonNode root = json("""
            {'status':'ok','results':[{'score':0.94,'recordings':[
              {'id':'r','title':'Super Trouper','duration':253,'sources':1045,'artists':[{'name':'ABBA'}],'releasegroups':[
                {'id':'rg-80s','title':"The 80s Collection",'type':'Album','secondarytypes':['Compilation'],'artists':[{'name':'Various Artists'}]},
                {'id':'rg-best','title':'The Collection','type':'Album','secondarytypes':['Compilation'],'artists':[{'name':'ABBA'}]},
                {'id':'rg-own','title':'Super Trouper','type':'Album','artists':[{'name':'ABBA'}]}]}]}]}
            """);
        AcoustIdClient.Match m = match(root, 250, null).orElseThrow();
        assertEquals("Super Trouper", m.album());
        assertEquals("rg-own", m.releaseGroupId());
        assertEquals(List.of("rg-own", "rg-best", "rg-80s"),
                AcoustIdClient.rankReleaseGroups(AcoustIdClient.bestRecording(root, 250), null).stream()
                        .map(g -> g.path("id").asText()).toList());
    }

    @Test
    void picksHighestScoreAndClosestDuration() throws Exception {
        JsonNode root = json("""
            {'status':'ok','results':[
              {'score':0.5,'recordings':[{'id':'r-low','title':'Wrong','duration':355,'artists':[{'name':'X'}]}]},
              {'score':0.95,'recordings':[
                {'id':'r-live','title':'Bohemian Rhapsody (Live)','duration':420,'artists':[{'name':'Queen'}]},
                {'id':'r-studio','title':'Bohemian Rhapsody','duration':355,'artists':[{'name':'Queen'}],
                 'releasegroups':[{'id':'rg-1','title':'Greatest Hits'},{'id':'rg-2','title':'A Night at the Opera'}]}
              ]}]}
            """);
        Optional<AcoustIdClient.Match> match = match(root, 354, "A Night at the Opera");
        assertTrue(match.isPresent());
        assertEquals("Queen", match.get().artist());
        assertEquals("Bohemian Rhapsody", match.get().title());
        assertEquals("r-studio", match.get().recordingId());
        // the album tag picks the matching release group instead of the first one
        assertEquals("A Night at the Opera", match.get().album());
        assertEquals("rg-2", match.get().releaseGroupId());
    }

    @Test
    void joinsFeaturedArtistsWithTheirJoinPhrase() throws Exception {
        JsonNode root = json("""
            {'status':'ok','results':[{'score':0.9,'recordings':[{'id':'r','title':'Song','duration':200,
              'artists':[{'name':'Helene Fischer','joinphrase':' feat. '},{'name':'Kerstin Ott'}]}]}]}
            """);
        assertEquals("Helene Fischer feat. Kerstin Ott", match(root, 200, null).orElseThrow().artist());
    }

    @Test
    void recordingsWithoutMetadataAreNoMatch() throws Exception {
        // what AcoustID answers when only ids are requested: a match must have title and artist
        JsonNode root = json("{'status':'ok','results':[{'score':0.99,'recordings':[{'id':'5b7672f2'}]}]}");
        assertTrue(match(root, 125, null).isEmpty());
    }

    @Test
    void realAnswerForMonkeysSpinningMonkeys() throws Exception {
        // shape of the live answer from 2026-11-30 (meta "recordings releasegroups")
        JsonNode root = json("""
            {'status':'ok','results':[{'id':'3a449da8','score':0.99996704,'recordings':[{'id':'5b7672f2',
              'title':'Monkeys Spinning Monkeys','duration':125,
              'artists':[{'id':'8292bf44','name':'Kevin MacLeod'}]}]}]}
            """);
        AcoustIdClient.Match m = match(root, 125, null).orElseThrow();
        assertEquals("Kevin MacLeod", m.artist());
        assertEquals("Monkeys Spinning Monkeys", m.title());
    }

    @Test
    void noRecordingsOrErrorMeansNoMatch() throws Exception {
        assertTrue(match(json("{'status':'ok','results':[{'score':0.9}]}"), 100, null).isEmpty());
        assertTrue(match(json("{'status':'ok','results':[]}"), 100, null).isEmpty());
        assertTrue(match(json("{'status':'error','error':{'message':'invalid API key'}}"), 100, null).isEmpty());
    }
}
