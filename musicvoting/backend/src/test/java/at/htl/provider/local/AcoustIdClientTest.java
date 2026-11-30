package at.htl.provider.local;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Choice of the recording from an AcoustID lookup response (design D5 step 3). */
class AcoustIdClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String s) throws Exception {
        return MAPPER.readTree(s.replace('\'', '"'));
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
        Optional<AcoustIdClient.Match> match = AcoustIdClient.parseBestMatch(root, 354, "A Night at the Opera");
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
        assertEquals("Helene Fischer feat. Kerstin Ott", AcoustIdClient.parseBestMatch(root, 200, null).orElseThrow().artist());
    }

    @Test
    void recordingsWithoutMetadataAreNoMatch() throws Exception {
        // what AcoustID answers when only ids are requested: a match must have title and artist
        JsonNode root = json("{'status':'ok','results':[{'score':0.99,'recordings':[{'id':'5b7672f2'}]}]}");
        assertTrue(AcoustIdClient.parseBestMatch(root, 125, null).isEmpty());
    }

    @Test
    void realAnswerForMonkeysSpinningMonkeys() throws Exception {
        // shape of the live answer from 2026-11-30 (meta "recordings releasegroups")
        JsonNode root = json("""
            {'status':'ok','results':[{'id':'3a449da8','score':0.99996704,'recordings':[{'id':'5b7672f2',
              'title':'Monkeys Spinning Monkeys','duration':125,
              'artists':[{'id':'8292bf44','name':'Kevin MacLeod'}]}]}]}
            """);
        AcoustIdClient.Match m = AcoustIdClient.parseBestMatch(root, 125, null).orElseThrow();
        assertEquals("Kevin MacLeod", m.artist());
        assertEquals("Monkeys Spinning Monkeys", m.title());
    }

    @Test
    void noRecordingsOrErrorMeansNoMatch() throws Exception {
        assertTrue(AcoustIdClient.parseBestMatch(json("{'status':'ok','results':[{'score':0.9}]}"), 100, null).isEmpty());
        assertTrue(AcoustIdClient.parseBestMatch(json("{'status':'ok','results':[]}"), 100, null).isEmpty());
        assertTrue(AcoustIdClient.parseBestMatch(json("{'status':'error','error':{'message':'invalid API key'}}"), 100, null).isEmpty());
    }
}
