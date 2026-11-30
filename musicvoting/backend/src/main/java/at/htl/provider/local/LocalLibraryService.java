package at.htl.provider.local;

import at.htl.domain.LocalTrack;
import at.htl.domain.LocalTrack.FingerprintState;
import at.htl.domain.LocalTrack.Source;
import at.htl.domain.LocalTrack.Status;
import at.htl.domain.TrackRecognitionCache;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.text.Normalizer;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.regex.Pattern;

/**
 * The catalogue of a local folder party: which file is which song, and which songs guests may
 * see. Only metadata lives here; the audio stays on the TV laptop (design D2).
 */
@ApplicationScoped
public class LocalLibraryService {

    /** At most this many audio files per party (local-library spec "Folder Size Is Limited to 5000 Songs"). */
    public static final int MAX_TRACKS = 5000;

    /** Largest accepted cover thumbnail (base64-decoded), about a 200 x 200 px JPEG. */
    static final int MAX_COVER_BYTES = 64 * 1024;

    /** Prefix of local artist keys stored in blocklist artist entries (design D14). */
    public static final String ARTIST_KEY_PREFIX = "local-artist:";

    private static final Pattern FEATURE_SPLIT = Pattern.compile(
            "\\s*(?:,|;|&|\\+|/|\\bfeat\\.?|\\bft\\.?|\\bfeaturing\\b|\\bx\\b|\\bvs\\.?|\\bund\\b|\\band\\b)\\s*",
            Pattern.CASE_INSENSITIVE);

    /** One file as the TV browser describes it after reading tags and the file name. */
    public record TrackUpload(String fileKey, String contentHash, String mimeType, Boolean playable,
                              Integer durationMs, String artist, String title, String album,
                              String source, String cover) {
    }

    // Current limit; only tests lower it, so they need not insert 5000 rows.
    private volatile int maxTracks = MAX_TRACKS;

    /** Lowers the 5000 limit in tests. */
    void setMaxTracks(int maxTracks) {
        this.maxTracks = maxTracks;
    }

    /** Result of one catalogue batch. {@code rejected} counts files over the 5000 limit. */
    public record UploadResult(int created, int updated, int rejected, boolean limitReached) {
    }

    /** Result of reattaching the folder after a TV reload. */
    public record ReattachResult(int matched, int missing, List<String> unknownFileKeys) {
    }

    /**
     * Stores a batch of files. Existing files (same {@code fileKey}) keep a fingerprint or host
     * result; their technical fields are refreshed. A cached recognition result is applied at once.
     */
    @Transactional
    public UploadResult upsert(String partyId, List<TrackUpload> uploads) {
        long count = LocalTrack.count("partyId", partyId);
        int created = 0;
        int updated = 0;
        int rejected = 0;
        for (TrackUpload u : uploads) {
            if (u == null || u.fileKey() == null || u.fileKey().isBlank()) {
                continue;
            }
            LocalTrack t = LocalTrack.find("partyId = ?1 AND fileKey = ?2", partyId, u.fileKey()).firstResult();
            boolean isNew = t == null;
            if (isNew) {
                if (count >= maxTracks) {
                    rejected++;
                    continue;
                }
                t = new LocalTrack();
                t.partyId = partyId;
                t.fileKey = u.fileKey();
                t.createdAt = OffsetDateTime.now();
                t.status = Status.UNKNOWN;
                t.source = Source.UNKNOWN;
            }
            t.contentHash = blankToNull(u.contentHash());
            t.mimeType = blankToNull(u.mimeType());
            t.playable = u.playable() == null || u.playable();
            t.durationMs = u.durationMs();
            byte[] cover = decodeCover(u.cover());
            if (cover != null) {
                t.coverThumb = cover;
                t.hasCover = true;
            }
            if (t.source != Source.HOST && t.source != Source.FINGERPRINT) {
                applyClientValues(t, u);
            }
            if (t.status == Status.MISSING) {
                t.status = Status.UNKNOWN;
            }
            if (isNew) {
                t.persist();
                count++;
                created++;
            } else {
                updated++;
            }
            applyCache(t);
            t.status = statusOf(t);
        }
        recomputeDuplicates(partyId);
        return new UploadResult(created, updated, rejected, count >= maxTracks && rejected > 0);
    }

    /**
     * Matches the files the TV sees after a reload against the stored catalogue (design D6):
     * stored files that are gone become {@code MISSING}, returning ones become visible again.
     * Keys the catalogue does not know are returned so the TV recognises them like new files.
     */
    @Transactional
    public ReattachResult reattach(String partyId, Collection<String> fileKeys) {
        Set<String> present = new HashSet<>(fileKeys == null ? List.of() : fileKeys);
        Set<String> known = new HashSet<>();
        int matched = 0;
        int missing = 0;
        for (LocalTrack t : LocalTrack.<LocalTrack>list("partyId", partyId)) {
            known.add(t.fileKey);
            if (present.contains(t.fileKey)) {
                matched++;
                if (t.status == Status.MISSING) {
                    t.status = Status.UNKNOWN;
                    t.status = statusOf(t);
                }
            } else if (t.status != Status.MISSING) {
                t.status = Status.MISSING;
                missing++;
            } else {
                missing++;
            }
        }
        recomputeDuplicates(partyId);
        List<String> unknown = present.stream().filter(k -> !known.contains(k)).sorted().toList();
        return new ReattachResult(matched, missing, unknown);
    }

    /** Applies a host correction; it is never overwritten by automatic recognition (design D9). */
    @Transactional
    public Optional<LocalTrack> correct(String partyId, UUID trackId, String artist, String title, String album) {
        LocalTrack t = LocalTrack.find("id = ?1 AND partyId = ?2", trackId, partyId).firstResult();
        if (t == null) {
            return Optional.empty();
        }
        t.artist = blankToNull(artist);
        t.title = blankToNull(title);
        t.album = blankToNull(album);
        t.source = Source.HOST;
        t.status = statusOf(t);
        recomputeDuplicates(partyId);
        return Optional.of(t);
    }

    /** Marks a track the TV could not play; it disappears for guests (local-library spec, broken file). */
    @Transactional
    public void markFailed(String partyId, UUID trackId) {
        LocalTrack t = LocalTrack.find("id = ?1 AND partyId = ?2", trackId, partyId).firstResult();
        if (t != null) {
            t.status = Status.FAILED;
        }
    }

    /** Remembers that a track started, so the refill prefers unplayed tracks (design D13). */
    @Transactional
    public void markPlayed(String partyId, UUID trackId) {
        LocalTrack.update("played = true WHERE id = ?1 AND partyId = ?2", trackId, partyId);
    }

    /**
     * Stores an AcoustID result for one track and in the shared cache. A {@code HOST} correction
     * stays; a match overwrites tag or file-name values (design D5 step 4).
     *
     * @param match null when AcoustID knew no match
     */
    @Transactional
    public void applyFingerprintResult(UUID trackId, AcoustIdClient.Match match) {
        LocalTrack t = LocalTrack.findById(trackId);
        if (t == null) {
            return;
        }
        if (t.contentHash != null && TrackRecognitionCache.findById(t.contentHash) == null) {
            TrackRecognitionCache c = new TrackRecognitionCache();
            c.contentHash = t.contentHash;
            c.matched = match != null;
            if (match != null) {
                c.artist = match.artist();
                c.title = match.title();
                c.album = match.album();
                c.mbRecordingId = match.recordingId();
                c.mbReleaseGroupId = match.releaseGroupId();
            }
            c.createdAt = OffsetDateTime.now();
            c.persist();
        }
        if (match == null) {
            t.fingerprintState = FingerprintState.NO_MATCH;
        } else {
            applyMatch(t, match.artist(), match.title(), match.album(), match.recordingId(), match.releaseGroupId());
        }
        t.status = statusOf(t);
        recomputeDuplicates(t.partyId);
    }

    /** Marks tracks whose fingerprint cannot be looked up (no API key). */
    @Transactional
    public void markFingerprintSkipped(String partyId, Collection<UUID> trackIds) {
        for (UUID id : trackIds) {
            LocalTrack.update("fingerprintState = ?1 WHERE id = ?2 AND partyId = ?3 AND fingerprintState = ?4",
                    FingerprintState.SKIPPED, id, partyId, FingerprintState.PENDING);
        }
    }

    /**
     * Tracks guests may see, optionally filtered by the query on artist, title and album. Matching
     * runs in Java, ignoring case and accents ("arzte" finds "Die Ärzte"), so it does not depend
     * on the database collation; a party has at most 5000 tracks.
     */
    @Transactional
    public List<LocalTrack> visible(String partyId, String query, int limit) {
        String q = normalizeArtist(query);
        List<LocalTrack> all = LocalTrack.list("partyId = ?1 AND status = ?2 ORDER BY artist, title", partyId, Status.OK);
        if (q.isEmpty()) {
            return all.subList(0, Math.min(limit, all.size()));
        }
        String[] words = q.split(" ");
        List<LocalTrack> hits = new ArrayList<>();
        for (LocalTrack t : all) {
            String haystack = normalizeArtist(t.artist) + " " + normalizeArtist(t.title) + " " + normalizeArtist(t.album);
            if (Arrays.stream(words).allMatch(haystack::contains)) {
                hits.add(t);
                if (hits.size() >= limit) {
                    break;
                }
            }
        }
        return hits;
    }

    /** Random visible tracks (empty dedicated search view in local parties, search spec). */
    @Transactional
    public List<LocalTrack> randomVisible(String partyId, int limit) {
        List<LocalTrack> all = LocalTrack.list("partyId = ?1 AND status = ?2", partyId, Status.OK);
        Collections.shuffle(all);
        return all.subList(0, Math.min(limit, all.size()));
    }

    /** All tracks of the party for the host's song list. */
    @Transactional
    public List<LocalTrack> all(String partyId) {
        return LocalTrack.list("partyId = ?1 ORDER BY status, artist, title, fileKey", partyId);
    }

    /** One visible track of this party, or empty. */
    @Transactional
    public Optional<LocalTrack> findVisible(String partyId, UUID trackId) {
        return LocalTrack.<LocalTrack>find("id = ?1 AND partyId = ?2", trackId, partyId).firstResultOptional()
                .filter(t -> t.status == Status.OK);
    }

    /** Pending tracks of a party, by id. */
    @Transactional
    public List<LocalTrack> pending(String partyId, Collection<UUID> trackIds) {
        if (trackIds.isEmpty()) {
            return List.of();
        }
        return LocalTrack.list("partyId = ?1 AND id IN ?2 AND fingerprintState = ?3",
                partyId, trackIds, FingerprintState.PENDING);
    }

    /** Counters for the setup page progress (read, recognised, unknown, problems). */
    @Transactional
    public Map<String, Long> counts(String partyId) {
        Map<String, Long> counts = new LinkedHashMap<>();
        counts.put("total", LocalTrack.count("partyId", partyId));
        counts.put("visible", LocalTrack.count("partyId = ?1 AND status = ?2", partyId, Status.OK));
        counts.put("unknown", LocalTrack.count("partyId = ?1 AND status = ?2", partyId, Status.UNKNOWN));
        counts.put("problems", LocalTrack.count("partyId = ?1 AND status IN ?2", partyId,
                List.of(Status.UNPLAYABLE, Status.MISSING, Status.FAILED)));
        counts.put("duplicates", LocalTrack.count("partyId = ?1 AND status = ?2", partyId, Status.DUPLICATE));
        counts.put("fingerprintPending", LocalTrack.count("partyId = ?1 AND fingerprintState = ?2",
                partyId, FingerprintState.PENDING));
        counts.put("fingerprinted", LocalTrack.count("partyId = ?1 AND source = ?2", partyId, Source.FINGERPRINT));
        return counts;
    }

    /** Distinct artists of the visible tracks matching the query (blocklist artist search, design D14). */
    @Transactional
    public List<Map<String, Object>> searchArtists(String partyId, String query) {
        String q = normalizeArtist(query);
        Map<String, String> byKey = new TreeMap<>();
        for (LocalTrack t : LocalTrack.<LocalTrack>list("partyId = ?1 AND status = ?2", partyId, Status.OK)) {
            for (String name : splitArtists(t.artist)) {
                String key = normalizeArtist(name);
                if (!key.isEmpty() && (q.isEmpty() || key.contains(q))) {
                    byKey.putIfAbsent(key, name.trim());
                }
            }
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map.Entry<String, String> e : byKey.entrySet()) {
            Map<String, Object> artist = new HashMap<>();
            artist.put("id", ARTIST_KEY_PREFIX + e.getKey());
            artist.put("name", e.getValue());
            artist.put("imageUrl", null);
            result.add(artist);
            if (result.size() >= 20) {
                break;
            }
        }
        return result;
    }

    // --- rules ---

    /** Guest visibility (design D7): recognised, playable, present and not a duplicate. */
    static Status statusOf(LocalTrack t) {
        if (t.status == Status.MISSING || t.status == Status.FAILED) {
            return t.status;
        }
        if (!t.playable) {
            return Status.UNPLAYABLE;
        }
        if (isBlank(t.artist) || isBlank(t.title)) {
            return Status.UNKNOWN;
        }
        if (t.duplicateOf != null) {
            return Status.DUPLICATE;
        }
        return Status.OK;
    }

    /**
     * Groups files that are the same recording (same MusicBrainz recording or same checksum);
     * the best file stays visible, the others become duplicates (design D7). Lossless files
     * (WAV, FLAC) win over lossy ones, then the older entry.
     */
    void recomputeDuplicates(String partyId) {
        List<LocalTrack> tracks = LocalTrack.list("partyId", partyId);
        Map<String, List<LocalTrack>> groups = new HashMap<>();
        for (LocalTrack t : tracks) {
            t.duplicateOf = null;
            if (t.status == Status.MISSING || t.status == Status.FAILED || !t.playable) {
                continue;
            }
            String key = t.mbRecordingId != null ? "mb:" + t.mbRecordingId
                    : t.contentHash != null ? "hash:" + t.contentHash : null;
            if (key != null) {
                groups.computeIfAbsent(key, k -> new ArrayList<>()).add(t);
            }
        }
        for (List<LocalTrack> group : groups.values()) {
            if (group.size() < 2) {
                continue;
            }
            group.sort(Comparator.comparing((LocalTrack t) -> isLossless(t.mimeType) ? 0 : 1)
                    .thenComparing(t -> t.createdAt, Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(t -> t.fileKey));
            LocalTrack primary = group.get(0);
            for (LocalTrack other : group.subList(1, group.size())) {
                other.duplicateOf = primary.id;
            }
        }
        for (LocalTrack t : tracks) {
            if (t.status == Status.DUPLICATE) {
                t.status = Status.UNKNOWN;
            }
            t.status = statusOf(t);
        }
    }

    /** Uses an earlier AcoustID result for the same file content, if any. */
    private void applyCache(LocalTrack t) {
        if (t.contentHash == null || t.source == Source.HOST || t.fingerprintState != FingerprintState.PENDING) {
            return;
        }
        TrackRecognitionCache c = TrackRecognitionCache.findById(t.contentHash);
        if (c == null) {
            return;
        }
        if (c.matched) {
            applyMatch(t, c.artist, c.title, c.album, c.mbRecordingId, c.mbReleaseGroupId);
        } else {
            t.fingerprintState = FingerprintState.NO_MATCH;
        }
    }

    private static void applyMatch(LocalTrack t, String artist, String title, String album,
                                   String recordingId, String releaseGroupId) {
        t.fingerprintState = FingerprintState.DONE;
        t.mbRecordingId = recordingId;
        t.mbReleaseGroupId = releaseGroupId;
        if (!t.hasCover && releaseGroupId != null) {
            t.coverUrl = "https://coverartarchive.org/release-group/" + releaseGroupId + "/front-250";
        }
        if (t.source == Source.HOST) {
            return;
        }
        t.artist = artist;
        t.title = title;
        if (album != null && !album.isBlank()) {
            t.album = album;
        }
        t.source = Source.FINGERPRINT;
    }

    private static void applyClientValues(LocalTrack t, TrackUpload u) {
        t.artist = blankToNull(u.artist());
        t.title = blankToNull(u.title());
        t.album = blankToNull(u.album());
        Source source;
        try {
            source = u.source() == null ? Source.UNKNOWN : Source.valueOf(u.source().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            source = Source.UNKNOWN;
        }
        // The client may only claim tag or file-name results; fingerprint and host are server-side.
        if (source != Source.TAG && source != Source.FILENAME) {
            source = Source.UNKNOWN;
        }
        t.source = isBlank(t.artist) || isBlank(t.title) ? Source.UNKNOWN : source;
    }

    /** Splits "A feat. B & C" into its artists; the whole name is kept as well. */
    public static List<String> splitArtists(String artist) {
        if (isBlank(artist)) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        names.add(artist.trim());
        for (String part : FEATURE_SPLIT.split(artist)) {
            if (!part.isBlank() && !names.contains(part.trim())) {
                names.add(part.trim());
            }
        }
        return names;
    }

    /** Lower case, accents removed, single spaces: "Hélène  Fischer" → "helene fischer". */
    public static String normalizeArtist(String name) {
        if (name == null) {
            return "";
        }
        String noAccents = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return noAccents.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /** Blocklist artist keys of a track's artist field (whole name and each featured artist). */
    public static List<String> artistKeys(String artist) {
        return splitArtists(artist).stream().map(n -> ARTIST_KEY_PREFIX + normalizeArtist(n)).distinct().toList();
    }

    private static boolean isLossless(String mime) {
        return mime != null && (mime.contains("wav") || mime.contains("flac"));
    }

    private static byte[] decodeCover(String base64) {
        if (isBlank(base64)) {
            return null;
        }
        try {
            String data = base64.contains(",") ? base64.substring(base64.indexOf(',') + 1) : base64;
            byte[] bytes = Base64.getDecoder().decode(data);
            return bytes.length > 0 && bytes.length <= MAX_COVER_BYTES ? bytes : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String blankToNull(String s) {
        return isBlank(s) ? null : s.trim();
    }
}
