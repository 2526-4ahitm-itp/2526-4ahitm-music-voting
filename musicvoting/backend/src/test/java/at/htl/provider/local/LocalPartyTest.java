package at.htl.provider.local;

import at.htl.domain.*;
import at.htl.endpoints.LoginEvent;
import at.htl.endpoints.LoginEventBus;
import at.htl.service.BlocklistService;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Local folder parties end to end on the backend: catalogue upload, visibility, duplicates,
 * reattach, host corrections, fingerprint results and cache, playback commands to the TV,
 * refill and blocklist (change add-local-folder-provider, local-library spec).
 */
@QuarkusTest
class LocalPartyTest {

    // Own PIN range so we never collide with other test classes on party_pin_active_idx.
    private static final AtomicInteger PIN_COUNTER = new AtomicInteger(76000);

    @Inject
    PartyRegistry partyRegistry;

    @Inject
    LoginEventBus eventBus;

    @Inject
    LocalLibraryService library;

    @Inject
    LocalRecognitionWorker worker;

    @Inject
    LocalMusicProvider provider;

    @Inject
    BlocklistService blocklistService;

    @InjectMock
    AcoustIdClient acoustId;

    private final List<String> partyIds = new ArrayList<>();
    private final List<String> cacheKeys = new ArrayList<>();
    private final List<LoginEvent> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void listen() {
        eventBus.stream().subscribe().with(events::add);
    }

    @AfterEach
    void cleanup() {
        library.setMaxTracks(LocalLibraryService.MAX_TRACKS);
        partyIds.forEach(id -> partyRegistry.remove(PartyId.of(id)));
        QuarkusTransaction.requiringNew().run(() -> {
            if (!partyIds.isEmpty()) {
                PartyEntity.update("currentlyPlayingEntryId = null WHERE id IN ?1", partyIds);
                QueueEntry.delete("partyId IN ?1", partyIds);
                PartyEntity.delete("id IN ?1", partyIds);
            }
            if (!cacheKeys.isEmpty()) {
                TrackRecognitionCache.delete("contentHash IN ?1", cacheKeys);
            }
        });
        partyIds.clear();
        cacheKeys.clear();
    }

    // --- helpers ---

    private String nextPin() {
        return String.format("%05d", PIN_COUNTER.getAndIncrement());
    }

    /** A local party in memory and in the DB. Returns {partyId, hostPin}. */
    private String[] newParty() {
        String partyId = UUID.randomUUID().toString();
        String pin = nextPin();
        String hostPin = nextPin();
        partyRegistry.register(new Party(PartyId.of(partyId), ProviderKind.LOCAL, pin, hostPin));
        partyIds.add(partyId);
        QuarkusTransaction.requiringNew().run(() -> {
            PartyEntity entity = new PartyEntity();
            entity.id = partyId;
            entity.providerKind = ProviderKind.LOCAL.name();
            entity.createdAt = OffsetDateTime.now();
            entity.pin = pin;
            entity.hostPin = hostPin;
            entity.persist();
        });
        return new String[]{partyId, hostPin};
    }

    private Party party(String id) {
        return partyRegistry.findById(id).orElseThrow();
    }

    private static Map<String, Object> file(String key, String artist, String title, String hash, String mime, boolean playable) {
        Map<String, Object> m = new HashMap<>();
        m.put("fileKey", key);
        m.put("artist", artist);
        m.put("title", title);
        m.put("album", null);
        m.put("contentHash", hash);
        m.put("mimeType", mime);
        m.put("playable", playable);
        m.put("durationMs", 200000);
        m.put("source", artist == null ? "UNKNOWN" : "TAG");
        return m;
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> upload(String[] p, List<Map<String, Object>> files) {
        return given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON)
                .body(Map.of("tracks", files, "totalFiles", files.size()))
                .when().post("/api/party/{id}/local/tracks", p[0])
                .then().statusCode(200)
                .extract().jsonPath().getMap("tracks");
    }

    private LocalTrack track(String trackId) {
        return QuarkusTransaction.requiringNew().call(() -> LocalTrack.findById(UUID.fromString(trackId)));
    }

    private List<String> searchUris(String partyId, String q) {
        return given().queryParam("q", q).queryParam("audience", "guest")
                .when().get("/api/party/{id}/track/search", partyId)
                .then().statusCode(200).extract().jsonPath().getList("tracks.items.uri");
    }

    private long eventsOf(String type, String partyId) {
        return events.stream().filter(e -> type.equals(e.type()) && partyId.equals(e.payload().get("partyId"))).count();
    }

    // --- party creation ---

    @Test
    void createLocalParty_returnsPinsAndProviderLocal() {
        String id = given().contentType(ContentType.JSON).body(Map.of("provider", "local"))
                .when().post("/api/party")
                .then().statusCode(201)
                .body("pin", matchesPattern("\\d{5}"))
                .body("hostPin", matchesPattern("\\d{5}"))
                .extract().path("id");
        partyIds.add(id);
        given().when().get("/api/party/{id}", id).then().statusCode(200).body("provider", equalTo("local"));
    }

    // --- catalogue ---

    @Test
    void upload_withoutHostPin_isRejected() {
        String[] p = newParty();
        given().contentType(ContentType.JSON).body(Map.of("tracks", List.of()))
                .when().post("/api/party/{id}/local/tracks", p[0]).then().statusCode(401);
    }

    @Test
    void upload_twice_createsNoDuplicateRows() {
        String[] p = newParty();
        List<Map<String, Object>> files = List.of(file("a.mp3|100", "Queen", "Bohemian Rhapsody", "h-a1", "audio/mpeg", true));
        upload(p, files);
        upload(p, files);
        assertEquals(1L, QuarkusTransaction.requiringNew().call(() -> LocalTrack.count("partyId", p[0])));
    }

    @Test
    void upload_overTheLimit_rejectsTheRestAndFlagsTheHint() {
        String[] p = newParty();
        library.setMaxTracks(2);
        given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON)
                .body(Map.of("tracks", List.of(
                        file("1.mp3|1", "A", "One", null, "audio/mpeg", true),
                        file("2.mp3|2", "A", "Two", null, "audio/mpeg", true),
                        file("3.mp3|3", "A", "Three", null, "audio/mpeg", true))))
                .when().post("/api/party/{id}/local/tracks", p[0])
                .then().statusCode(200)
                .body("created", equalTo(2))
                .body("rejected", equalTo(1))
                .body("limitReached", equalTo(true));
    }

    @Test
    void search_findsOnlyVisibleSongsOfThisParty() {
        String[] p = newParty();
        String[] other = newParty();
        Map<String, String> ids = upload(p, List.of(
                file("queen.mp3|1", "Queen", "Bohemian Rhapsody", "h-s1", "audio/mpeg", true),
                file("track07.wav|2", null, null, "h-s2", "audio/wav", true),
                file("queen2.ogg|3", "Queen", "Radio Ga Ga", "h-s3", "audio/ogg", false)));
        upload(other, List.of(file("q.mp3|9", "Queen", "Other Party Song", "h-s9", "audio/mpeg", true)));

        List<String> uris = searchUris(p[0], "queen");
        assertEquals(List.of("local:" + ids.get("queen.mp3|1")), uris);
        assertEquals(LocalTrack.Status.UNKNOWN, track(ids.get("track07.wav|2")).status);
        assertEquals(LocalTrack.Status.UNPLAYABLE, track(ids.get("queen2.ogg|3")).status);
        // the unknown file is not found by its file name either
        assertTrue(searchUris(p[0], "track07").isEmpty());
    }

    @Test
    void emptySearch_returnsVisibleSongsFromTheFolder() {
        String[] p = newParty();
        upload(p, List.of(file("a.mp3|1", "A", "One", null, "audio/mpeg", true),
                file("b.mp3|2", null, null, null, "audio/mpeg", true)));
        assertEquals(1, searchUris(p[0], "").size());
    }

    @Test
    void sameContent_isShownOnce_losslessFileWins() {
        String[] p = newParty();
        Map<String, String> ids = upload(p, List.of(
                file("Dancing Queen.mp3|1", "ABBA", "Dancing Queen", "same-hash", "audio/mpeg", true),
                file("Dancing Queen.wav|2", "ABBA", "Dancing Queen", "same-hash", "audio/wav", true)));
        assertEquals(List.of("local:" + ids.get("Dancing Queen.wav|2")), searchUris(p[0], "dancing queen"));
        assertEquals(LocalTrack.Status.DUPLICATE, track(ids.get("Dancing Queen.mp3|1")).status);
    }

    @Test
    void reattach_hidesMissingFiles_andKeepsTheQueue() {
        String[] p = newParty();
        Map<String, String> ids = upload(p, List.of(
                file("a.mp3|1", "A", "One", null, "audio/mpeg", true),
                file("b.mp3|2", "B", "Two", null, "audio/mpeg", true)));
        assertEquals(200, provider.addTracksToPlaylist(party(p[0]), List.of("local:" + ids.get("a.mp3|1"))).getStatus());

        given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON)
                .body(Map.of("fileKeys", List.of("a.mp3|1", "new.mp3|5")))
                .when().post("/api/party/{id}/local/reattach", p[0])
                .then().statusCode(200)
                .body("matched", equalTo(1))
                .body("missing", equalTo(1))
                .body("unknownFileKeys", org.hamcrest.Matchers.contains("new.mp3|5"));

        assertEquals(LocalTrack.Status.MISSING, track(ids.get("b.mp3|2")).status);
        assertTrue(searchUris(p[0], "two").isEmpty());
        assertEquals(1, provider.getQueue(party(p[0])).size());
    }

    // --- host correction ---

    @Test
    void correction_makesUnknownSongVisible_andEndsTheLookup() {
        String[] p = newParty();
        Map<String, String> ids = upload(p, List.of(file("x.wav|1", null, null, "h-corr", "audio/wav", true)));
        String id = ids.get("x.wav|1");
        events.clear();

        given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON)
                .body(Map.of("artist", "Die Ärzte", "title", "Schrei nach Liebe"))
                .when().patch("/api/party/{id}/local/tracks/{t}", p[0], id)
                .then().statusCode(200).body("source", equalTo("HOST")).body("status", equalTo("OK"));

        assertEquals(List.of("local:" + id), searchUris(p[0], "ärzte"));
        // a named song needs no lookup any more
        assertEquals(LocalTrack.FingerprintState.SKIPPED, track(id).fingerprintState);
        // the correction belongs to this party only
        assertNull(QuarkusTransaction.requiringNew().call(() -> TrackRecognitionCache.findById("h-corr")));
        assertTrue(eventsOf("local-catalog-updated", p[0]) >= 1);
    }

    @Test
    void correction_withoutHostPin_isRejected() {
        String[] p = newParty();
        String id = upload(p, List.of(file("x.wav|1", null, null, null, "audio/wav", true))).get("x.wav|1");
        given().contentType(ContentType.JSON).body(Map.of("artist", "A", "title", "B"))
                .when().patch("/api/party/{id}/local/tracks/{t}", p[0], id).then().statusCode(401);
    }

    // --- fingerprint recognition ---

    @Test
    void fingerprintMatch_overwritesTags_butNotAHostCorrection() throws Exception {
        String[] p = newParty();
        cacheKeys.addAll(List.of("h-fp1", "h-fp2"));
        Map<String, String> ids = upload(p, List.of(
                file("a.mp3|1", "Queen", "Bohemian Rapsody", "h-fp1", "audio/mpeg", true),
                file("b.mp3|2", null, null, "h-fp2", "audio/mpeg", true)));
        AcoustIdClient.Match match = new AcoustIdClient.Match("Queen", "Bohemian Rhapsody", "A Night at the Opera", "rec-1", "rg-1");
        when(acoustId.lookup(anyString(), anyInt(), any())).thenReturn(Optional.of(match));

        // host corrects b before its lookup finishes
        library.correct(p[0], UUID.fromString(ids.get("b.mp3|2")), "Mein", "Lied", null);
        worker.process(new LocalRecognitionWorker.Job(p[0], UUID.fromString(ids.get("a.mp3|1")), "FP", 355, null));
        worker.process(new LocalRecognitionWorker.Job(p[0], UUID.fromString(ids.get("b.mp3|2")), "FP", 355, null));

        LocalTrack a = track(ids.get("a.mp3|1"));
        assertEquals("Bohemian Rhapsody", a.title);
        assertEquals(LocalTrack.Source.FINGERPRINT, a.source);
        assertEquals("https://coverartarchive.org/release-group/rg-1/front-250", a.coverUrl);
        LocalTrack b = track(ids.get("b.mp3|2"));
        assertEquals("Lied", b.title);
        assertEquals(LocalTrack.Source.HOST, b.source);
    }

    @Test
    void onlySongsWithoutANameWaitForALookup() {
        String[] p = newParty();
        when(acoustId.isConfigured()).thenReturn(true);
        Map<String, String> ids = upload(p, List.of(
                file("ABBA - Super Trouper.mp3|1", "ABBA", "Super Trouper", "h-n1", "audio/mpeg", true),
                file("Musik.mp3|2", null, null, "h-n2", "audio/mpeg", true)));
        String named = ids.get("ABBA - Super Trouper.mp3|1");
        assertEquals(LocalTrack.FingerprintState.SKIPPED, track(named).fingerprintState);
        assertEquals(LocalTrack.FingerprintState.PENDING, track(ids.get("Musik.mp3|2")).fingerprintState);
        // even if a client sends a fingerprint of a named song, it is not looked up
        given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON)
                .body(List.of(Map.of("trackId", named, "fingerprint", "AQAA", "durationSeconds", 250)))
                .when().post("/api/party/{id}/local/fingerprints", p[0])
                .then().statusCode(202).body("queued", equalTo(0));
    }

    /** Uploads one unnamed file with this checksum into a new party and returns its track. */
    private LocalTrack unnamedInNewParty(String hash) {
        return track(upload(newParty(), List.of(file("Musik.mp3|1", null, null, hash, "audio/mpeg", true))).get("Musik.mp3|1"));
    }

    private void recognise(LocalTrack t, AcoustIdClient.Match match) throws Exception {
        when(acoustId.lookup(anyString(), anyInt(), any())).thenReturn(Optional.ofNullable(match));
        worker.process(new LocalRecognitionWorker.Job(t.partyId, t.id, "FP", 355, null));
    }

    private void changeCache(String hash, java.util.function.Consumer<TrackRecognitionCache> change) {
        QuarkusTransaction.requiringNew().run(() -> change.accept(TrackRecognitionCache.findById(hash)));
    }

    @Test
    void secondParty_usesTheCache_butKeepsNamesOfNamedFiles() throws Exception {
        cacheKeys.add("h-cache");
        recognise(unnamedInNewParty("h-cache"), new AcoustIdClient.Match("Queen", "Bohemian Rhapsody", "A Night at the Opera", "rec-c", "rg-c"));

        LocalTrack t = unnamedInNewParty("h-cache");
        assertEquals("Queen", t.artist);
        assertEquals(LocalTrack.FingerprintState.DONE, t.fingerprintState, "nothing left to look up");
        assertEquals(LocalTrack.Status.OK, t.status);
        assertEquals("https://coverartarchive.org/release-group/rg-c/front-250", t.coverUrl);

        LocalTrack named = track(upload(newParty(), List.of(
                file("B - Lied.mp3|1", "B", "Lied", "h-cache", "audio/mpeg", true))).get("B - Lied.mp3|1"));
        assertEquals("B", named.artist);
    }

    @Test
    void cachedMatch_expiresAfter90Days_andIsOverwritten() throws Exception {
        cacheKeys.add("h-old");
        recognise(unnamedInNewParty("h-old"), new AcoustIdClient.Match("Falsch", "Falsch", null, "rec-x", null));
        changeCache("h-old", c -> c.createdAt = OffsetDateTime.now().minusDays(89));
        assertEquals("Falsch", unnamedInNewParty("h-old").artist);
        changeCache("h-old", c -> c.createdAt = OffsetDateTime.now().minusDays(91));
        LocalTrack t = unnamedInNewParty("h-old");
        assertEquals(LocalTrack.FingerprintState.PENDING, t.fingerprintState);

        recognise(t, new AcoustIdClient.Match("Adele", "Hello", null, "rec-h", null));
        assertEquals("Adele", unnamedInNewParty("h-old").artist);
    }

    @Test
    void cachedNoMatch_expiresAfter30Days() throws Exception {
        cacheKeys.add("h-none");
        recognise(unnamedInNewParty("h-none"), null);
        assertEquals(LocalTrack.FingerprintState.NO_MATCH, unnamedInNewParty("h-none").fingerprintState);
        changeCache("h-none", c -> c.createdAt = OffsetDateTime.now().minusDays(31));
        assertEquals(LocalTrack.FingerprintState.PENDING, unnamedInNewParty("h-none").fingerprintState);
    }

    @Test
    void cacheOfAnOlderMatcher_isIgnored() throws Exception {
        cacheKeys.add("h-ver");
        recognise(unnamedInNewParty("h-ver"), new AcoustIdClient.Match("Falsch", "Falsch", null, "rec-x", null));
        changeCache("h-ver", c -> c.matcherVersion = TrackRecognitionCache.MATCHER_VERSION - 1);
        assertEquals(LocalTrack.FingerprintState.PENDING, unnamedInNewParty("h-ver").fingerprintState);
    }

    @Test
    void namedDuplicates_needTheSameLength() {
        String[] p = newParty();
        Map<String, Object> live = file("live.mp3|3", "ABBA", "Dancing Queen", "h-d3", "audio/mpeg", true);
        live.put("durationMs", 260000);
        Map<String, Object> noLength = file("ohne.mp3|4", "ABBA", "Dancing Queen", "h-d4", "audio/mpeg", true);
        noLength.put("durationMs", null);
        Map<String, Object> wav = file("b.wav|2", "Abba", "Dancing  Queen", "h-d2", "audio/wav", true);
        wav.put("durationMs", 202000);
        Map<String, String> ids = upload(p, List.of(
                file("a.mp3|1", "ABBA", "Dancing Queen", "h-d1", "audio/mpeg", true), wav, live, noLength));
        assertEquals(LocalTrack.Status.DUPLICATE, track(ids.get("a.mp3|1")).status);
        assertEquals(LocalTrack.Status.OK, track(ids.get("b.wav|2")).status, "the lossless file stays");
        assertEquals(LocalTrack.Status.OK, track(ids.get("live.mp3|3")).status);
        assertEquals(LocalTrack.Status.OK, track(ids.get("ohne.mp3|4")).status);
    }

    @Test
    void noMatch_keepsTagValues() throws Exception {
        String[] p = newParty();
        cacheKeys.add("h-nomatch");
        String id = upload(p, List.of(file("a.mp3|1", "Lokale Band", "Probe", "h-nomatch", "audio/mpeg", true))).get("a.mp3|1");
        when(acoustId.lookup(anyString(), anyInt(), any())).thenReturn(Optional.empty());
        worker.process(new LocalRecognitionWorker.Job(p[0], UUID.fromString(id), "FP", 100, null));
        LocalTrack t = track(id);
        assertEquals("Probe", t.title);
        assertEquals(LocalTrack.FingerprintState.NO_MATCH, t.fingerprintState);
    }

    @Test
    void fingerprints_withoutApiKey_areSkipped() {
        String[] p = newParty();
        List<Map<String, Object>> files = List.of(file("a.mp3|1", null, null, null, "audio/mpeg", true));
        String id = upload(p, files).get("a.mp3|1");
        when(acoustId.isConfigured()).thenReturn(false);
        given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON)
                .body(List.of(Map.of("trackId", id, "fingerprint", "AQAA", "durationSeconds", 30)))
                .when().post("/api/party/{id}/local/fingerprints", p[0])
                .then().statusCode(202).body("configured", equalTo(false));
        assertEquals(LocalTrack.FingerprintState.SKIPPED, track(id).fingerprintState);
        given().header("Authorization", "Bearer " + p[1]).when().get("/api/party/{id}/local/status", p[0])
                .then().statusCode(200).body("acoustidConfigured", equalTo(false));
        // choosing the folder again gives the unknown song another chance
        upload(p, files);
        assertEquals(LocalTrack.FingerprintState.PENDING, track(id).fingerprintState);
    }

    // --- cover ---

    @Test
    void embeddedCover_isServedAsJpeg() {
        String[] p = newParty();
        Map<String, Object> f = file("a.mp3|1", "A", "B", null, "audio/mpeg", true);
        f.put("cover", Base64.getEncoder().encodeToString(new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2, 3}));
        String id = upload(p, List.of(f)).get("a.mp3|1");
        given().when().get("/api/party/{id}/local/tracks/{t}/cover", p[0], id)
                .then().statusCode(200).contentType("image/jpeg");
        assertEquals("/api/party/" + p[0] + "/local/tracks/" + id + "/cover",
                given().queryParam("q", "B").when().get("/api/party/{id}/track/search", p[0])
                        .then().extract().path("tracks.items[0].album.images[0].url"));
    }

    @Test
    void songWithoutCover_hasNoImage() {
        String[] p = newParty();
        upload(p, List.of(file("a.mp3|1", "A", "B", null, "audio/mpeg", true)));
        given().queryParam("q", "B").when().get("/api/party/{id}/track/search", p[0])
                .then().body("tracks.items[0].album.images", empty());
    }

    // --- playback on the TV ---

    @Test
    void playControls_needTheTvStartClick() {
        String[] p = newParty();
        String id = upload(p, List.of(file("a.mp3|1", "A", "B", null, "audio/mpeg", true))).get("a.mp3|1");
        provider.addTracksToPlaylist(party(p[0]), List.of("local:" + id));

        given().when().get("/api/party/{id}/track/current", p[0]).then().body("deviceActive", equalTo(false));
        given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON).when().post("/api/party/{id}/track/start", p[0])
                .then().statusCode(400);

        given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON).when().post("/api/party/{id}/local/player/ready", p[0])
                .then().statusCode(200).body("ready", equalTo(true));
        given().when().get("/api/party/{id}/track/current", p[0]).then().body("deviceActive", equalTo(true));
    }

    @Test
    void skip_sendsLocalPlayForTheNextSong_andTrackChanged() {
        String[] p = newParty();
        Map<String, String> ids = upload(p, List.of(
                file("a.mp3|1", "A", "One", null, "audio/mpeg", true),
                file("b.mp3|2", "B", "Two", null, "audio/mpeg", true)));
        Party party = party(p[0]);
        party.setLocalPlayerReady(true);
        provider.addTracksToPlaylist(party, List.of("local:" + ids.get("a.mp3|1")));
        provider.addTracksToPlaylist(party, List.of("local:" + ids.get("b.mp3|2")));
        given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON).when().post("/api/party/{id}/track/start", p[0]).then().statusCode(200);
        events.clear();

        given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON).when().post("/api/party/{id}/track/next", p[0])
                .then().statusCode(200).body("status", equalTo("playing"));

        LoginEvent play = events.stream().filter(e -> "local-play".equals(e.type())).findFirst().orElseThrow();
        assertEquals(ids.get("b.mp3|2"), play.payload().get("trackId"));
        assertEquals(1, eventsOf("track-changed", p[0]));
        assertEquals("Two", given().when().get("/api/party/{id}/track/current", p[0]).then().extract().path("track.name"));
    }

    @Test
    void pauseAndResume_sendCommandsWithThePosition() {
        String[] p = newParty();
        String id = upload(p, List.of(file("a.mp3|1", "A", "One", null, "audio/mpeg", true))).get("a.mp3|1");
        Party party = party(p[0]);
        party.setLocalPlayerReady(true);
        provider.addTracksToPlaylist(party, List.of("local:" + id));
        provider.startFirstSongWithoutRemoving(party);
        events.clear();

        given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON).when().post("/api/party/{id}/track/pause", p[0]).then().statusCode(200);
        given().when().get("/api/party/{id}/track/current", p[0]).then().body("isPlaying", equalTo(false));
        given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON).when().post("/api/party/{id}/track/resume", p[0]).then().statusCode(200);

        assertEquals(1, eventsOf("local-pause", p[0]));
        LoginEvent resume = events.stream().filter(e -> "local-resume".equals(e.type())).findFirst().orElseThrow();
        assertEquals(id, resume.payload().get("trackId"));
        assertNotNull(resume.payload().get("positionMs"));
    }

    @Test
    void failedSong_isHidden_andTheNextOneStarts() {
        String[] p = newParty();
        Map<String, String> ids = upload(p, List.of(
                file("kaputt.mp3|1", "A", "Kaputt", null, "audio/mpeg", true),
                file("b.mp3|2", "B", "Gut", null, "audio/mpeg", true)));
        Party party = party(p[0]);
        party.setLocalPlayerReady(true);
        provider.addTracksToPlaylist(party, List.of("local:" + ids.get("kaputt.mp3|1"), "local:" + ids.get("b.mp3|2")));
        provider.startFirstSongWithoutRemoving(party);

        given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON)
                .body(Map.of("trackId", ids.get("kaputt.mp3|1")))
                .when().post("/api/party/{id}/local/playback/failed", p[0])
                .then().statusCode(200);

        assertEquals(LocalTrack.Status.FAILED, track(ids.get("kaputt.mp3|1")).status);
        assertTrue(searchUris(p[0], "kaputt").isEmpty());
        assertEquals("Gut", given().when().get("/api/party/{id}/track/current", p[0]).then().extract().path("track.name"));
    }

    @Test
    void tvReady_reportsTheCurrentSongToResume() {
        String[] p = newParty();
        String id = upload(p, List.of(file("a.mp3|1", "A", "One", null, "audio/mpeg", true))).get("a.mp3|1");
        Party party = party(p[0]);
        party.setLocalPlayerReady(true);
        provider.addTracksToPlaylist(party, List.of("local:" + id));
        provider.startFirstSongWithoutRemoving(party);
        party.setLocalPlayerReady(false); // TV reloaded

        given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON).when().post("/api/party/{id}/local/player/ready", p[0])
                .then().statusCode(200)
                .body("current.trackId", equalTo(id))
                .body("current.paused", equalTo(false));
    }

    // --- refill ---

    @Test
    void refill_prefersUnplayedSongs_andRepeatsOnlyWhenAllPlayed() {
        String[] p = newParty();
        Map<String, String> ids = upload(p, List.of(
                file("a.mp3|1", "A", "One", null, "audio/mpeg", true),
                file("b.mp3|2", "B", "Two", null, "audio/mpeg", true)));
        Party party = party(p[0]);
        library.markPlayed(p[0], UUID.fromString(ids.get("a.mp3|1")));

        provider.refillQueue(party);
        List<Map<String, Object>> queue = provider.getQueue(party);
        assertEquals(1, queue.size());
        assertEquals("local:" + ids.get("b.mp3|2"), queue.get(0).get("uri"));

        // nothing more is added while a song waits
        provider.refillQueue(party);
        assertEquals(1, provider.getQueue(party).size());

        // all played → a played song may come again
        library.markPlayed(p[0], UUID.fromString(ids.get("b.mp3|2")));
        QuarkusTransaction.requiringNew().run(() -> QueueEntry.delete("partyId", p[0]));
        provider.refillQueue(party);
        assertEquals(1, provider.getQueue(party).size());
    }

    // --- prepare-next (preload ~3 s before a song ends, playback spec "Empty Queue Behavior") ---

    /** A party with three folder songs, "One" queued by a guest and playing. Returns the track ids. */
    private Map<String, String> partyPlayingOne(String[] p) {
        Map<String, String> ids = upload(p, List.of(
                file("a.mp3|1", "A", "One", null, "audio/mpeg", true),
                file("b.mp3|2", "B", "Two", null, "audio/mpeg", true),
                file("c.mp3|3", "C", "Three", null, "audio/mpeg", true)));
        Party party = party(p[0]);
        party.setLocalPlayerReady(true);
        provider.addTracksToPlaylist(party, List.of("local:" + ids.get("a.mp3|1")));
        provider.startFirstSongWithoutRemoving(party);
        return ids;
    }

    private long autoFilledCount(String partyId) {
        return QuarkusTransaction.requiringNew().call(() -> QueueEntry.count("partyId = ?1 and autofilled = true", partyId));
    }

    @Test
    void prepareNext_withoutHostPin_isRejected() {
        String[] p = newParty();
        partyPlayingOne(p);

        given().contentType(ContentType.JSON).when().post("/api/party/{id}/track/prepare-next", p[0])
                .then().statusCode(401);
        assertEquals(0, autoFilledCount(p[0]));
    }

    @Test
    void prepareNext_whenNothingWaits_addsExactlyOneAutoFilledSong() {
        String[] p = newParty();
        partyPlayingOne(p);

        given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON)
                .when().post("/api/party/{id}/track/prepare-next", p[0])
                .then().statusCode(204);
        assertEquals(2, provider.getQueue(party(p[0])).size());
        assertEquals(1, autoFilledCount(p[0]));

        // A second preload for the same song adds nothing: a song is already waiting.
        given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON)
                .when().post("/api/party/{id}/track/prepare-next", p[0])
                .then().statusCode(204);
        assertEquals(2, provider.getQueue(party(p[0])).size());
        assertEquals(1, autoFilledCount(p[0]));
    }

    @Test
    void prepareNext_whileAGuestSongWaits_addsNothing() {
        String[] p = newParty();
        Map<String, String> ids = partyPlayingOne(p);
        provider.addTracksToPlaylist(party(p[0]), List.of("local:" + ids.get("b.mp3|2")));

        given().header("Authorization", "Bearer " + p[1]).contentType(ContentType.JSON)
                .when().post("/api/party/{id}/track/prepare-next", p[0])
                .then().statusCode(204);

        List<Map<String, Object>> queue = provider.getQueue(party(p[0]));
        assertEquals(List.of("One", "Two"), queue.stream().map(t -> t.get("name")).toList());
        assertEquals(0, autoFilledCount(p[0]));
    }

    @Test
    void emptyFolder_meansEmptyQueue() {
        String[] p = newParty();
        Party party = party(p[0]);
        party.setLocalPlayerReady(true);
        provider.refillQueue(party);
        assertTrue(provider.getQueue(party).isEmpty());
        assertEquals("Warteschlange ist leer",
                ((Map<?, ?>) provider.playNextAndRemove(party).getEntity()).get("message"));
    }

    // --- blocklist ---

    @Test
    void blockedArtist_coversFeaturesAndAccents() {
        String[] p = newParty();
        Map<String, String> ids = upload(p, List.of(
                file("a.mp3|1", "Helene Fischer", "Atemlos", null, "audio/mpeg", true),
                file("b.mp3|2", "Hélène Fischer feat. Kerstin Ott", "Zusammen", null, "audio/mpeg", true),
                file("c.mp3|3", "Kerstin Ott", "Die immer lacht", null, "audio/mpeg", true)));
        String key = (String) provider.searchArtists(party(p[0]), "helene").get(0).get("id");
        assertEquals("local-artist:helene fischer", key);
        blocklistService.add(p[0], BlocklistKind.ARTIST, key, "Helene Fischer", null);

        // guests only see the song without Helene Fischer
        assertEquals(List.of("local:" + ids.get("c.mp3|3")), searchUris(p[0], ""));
        assertFalse(searchUris(p[0], "fischer").contains("local:" + ids.get("b.mp3|2")));
        assertEquals(403, provider.addTracksToPlaylist(party(p[0]), List.of("local:" + ids.get("b.mp3|2"))).getStatus());
    }

    @Test
    void blockedWord_and_blockedSong_work_likeInSpotifyParties() {
        String[] p = newParty();
        Map<String, String> ids = upload(p, List.of(
                file("a.mp3|1", "Band", "Song (Live)", null, "audio/mpeg", true),
                file("b.mp3|2", "Band", "Oliver", null, "audio/mpeg", true)));
        blocklistService.add(p[0], BlocklistKind.WORD, "live", null, null);
        assertEquals(403, provider.addTracksToPlaylist(party(p[0]), List.of("local:" + ids.get("a.mp3|1"))).getStatus());
        assertEquals(200, provider.addTracksToPlaylist(party(p[0]), List.of("local:" + ids.get("b.mp3|2"))).getStatus());

        String[] p2 = newParty();
        String id = upload(p2, List.of(file("c.mp3|1", "X", "Y", null, "audio/mpeg", true))).get("c.mp3|1");
        blocklistService.add(p2[0], BlocklistKind.TRACK, "local:" + id, "Y – X", null);
        assertEquals(403, provider.addTracksToPlaylist(party(p2[0]), List.of("local:" + id)).getStatus());
    }

    // --- suggestions (change add-search-suggestions) ---

    private io.restassured.path.json.JsonPath suggestions(String partyId, boolean guest) {
        var req = given();
        if (guest) {
            req = req.queryParam("audience", "guest");
        }
        return req.when().get("/api/party/{id}/track/suggestions", partyId)
                .then().statusCode(200).extract().jsonPath();
    }

    @Test
    void suggestions_areVisibleFolderSongs_withoutQueuedOnes() {
        String[] p = newParty();
        List<Map<String, Object>> files = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            files.add(file("s" + i + ".mp3|" + i, "Band " + i, "Song " + i, null, "audio/mpeg", true));
        }
        files.add(file("unknown.wav|90", null, null, null, "audio/wav", true));
        files.add(file("unplayable.ogg|91", "Band X", "Not Playable", null, "audio/ogg", false));
        Map<String, String> ids = upload(p, files);
        String queued1 = "local:" + ids.get("s1.mp3|1");
        String queued2 = "local:" + ids.get("s2.mp3|2");
        provider.addTracksToPlaylist(party(p[0]), List.of(queued1));
        provider.addTracksToPlaylist(party(p[0]), List.of(queued2));

        List<String> uris = suggestions(p[0], true).getList("tracks.items.uri");
        assertEquals(10, uris.size());
        assertEquals(10, new HashSet<>(uris).size(), "no song twice");
        assertFalse(uris.contains(queued1));
        assertFalse(uris.contains(queued2));
        assertFalse(uris.contains("local:" + ids.get("unknown.wav|90")));
        assertFalse(uris.contains("local:" + ids.get("unplayable.ogg|91")));
    }

    @Test
    void suggestions_hideBannedArtistsForGuests_andFlagThemForTheHost() {
        String[] p = newParty();
        Map<String, String> ids = upload(p, List.of(
                file("a.mp3|1", "Helene Fischer", "Atemlos", null, "audio/mpeg", true),
                file("b.mp3|2", "Kerstin Ott", "Die immer lacht", null, "audio/mpeg", true)));
        blocklistService.add(p[0], BlocklistKind.ARTIST, "local-artist:helene fischer", "Helene Fischer", null);

        var guest = suggestions(p[0], true);
        assertEquals(List.of("local:" + ids.get("b.mp3|2")), guest.getList("tracks.items.uri"));
        assertNull(guest.get("hiddenHint"), "suggestions carry no hidden hint");

        var host = suggestions(p[0], false);
        assertEquals(2, host.getList("tracks.items").size());
        String blockedUri = "local:" + ids.get("a.mp3|1");
        assertEquals(List.of(true), host.getList("tracks.items.findAll { it.uri == '" + blockedUri + "' }.blocked"));
    }

    @Test
    void suggestions_areEmpty_whenEveryVisibleSongIsQueued() {
        String[] p = newParty();
        Map<String, String> ids = upload(p, List.of(file("a.mp3|1", "A", "One", null, "audio/mpeg", true)));
        provider.addTracksToPlaylist(party(p[0]), List.of("local:" + ids.get("a.mp3|1")));
        assertTrue(suggestions(p[0], true).getList("tracks.items").isEmpty());
    }

    @Test
    void suggestions_ofAnUnknownParty_are404() {
        given().when().get("/api/party/{id}/track/suggestions", UUID.randomUUID().toString())
                .then().statusCode(404);
    }
}
