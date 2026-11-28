package com.brouken.player;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ResumePositionsTest {
    private static final String FILE_URI = "file:///storage/emulated/0/Movies/a.mp4";
    private static final String DOC_A = "content://com.android.externalstorage.documents/document/primary%3AMovies%2Ffilm.mp4";
    private static final String DOC_B = "content://com.android.externalstorage.documents/tree/primary%3AMovies/document/primary%3AMovies%2Ffilm.mp4";

    /** Same idea as Prefs.TRAIL_RESOLVER without android.net.Uri: last part after ':' of the path. */
    private static final ResumePositions.TrailResolver TRAIL = uriString -> {
        if (!uriString.startsWith("content://"))
            return null;
        String path = uriString.substring(uriString.indexOf('/', "content://".length()));
        int tree = path.indexOf("/document/");
        if (tree >= 0)
            path = path.substring(tree);
        path = path.replace("%3A", ":").replace("%2F", "/");
        final String[] parts = path.split(":");
        final String trail = parts.length > 1 ? parts[parts.length - 1] : path;
        return trail.isEmpty() ? null : trail;
    };

    private static ResumePositions empty() {
        return new ResumePositions(TRAIL);
    }

    private static byte[] legacyFile(Map<String, Long> legacy) throws Exception {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final ObjectOutputStream os = new ObjectOutputStream(out);
        os.writeObject(new LinkedHashMap<>(legacy));
        os.flush();
        return out.toByteArray();
    }

    private static byte[] bytes(ResumePositions positions) throws Exception {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        positions.write(out);
        return out.toByteArray();
    }

    private static ResumePositions read(byte[] data) throws Exception {
        return ResumePositions.read(new ByteArrayInputStream(data), TRAIL);
    }

    private static List<String> mainKeys(ResumePositions positions) {
        final List<String> keys = new ArrayList<>();
        for (String key : positions.snapshot().keySet()) {
            if (!ResumePositions.isAliasKey(key))
                keys.add(key);
        }
        return keys;
    }

    @Test
    public void sha256HexTestVectors() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                ResumePositions.sha256Hex(""));
        assertEquals("0d4a0381aa928f08a4e35af581e7d36cc9a1f1b1fbd37cbdf68f743f04f89ba8",
                ResumePositions.sha256Hex(FILE_URI));
        assertEquals("c1d8911258e49dd96ca642982561dc913485f6098eb95e4a242d29106bca1d4a",
                ResumePositions.sha256Hex("Movies/film.mp4"));
    }

    @Test
    public void storesPositionUnderHashedKeyOnly() {
        final ResumePositions positions = empty();
        positions.put(FILE_URI, 4200L);

        assertEquals(4200L, positions.get(FILE_URI));
        assertEquals(0L, positions.get("file:///storage/emulated/0/Movies/b.mp4"));
        final Map<String, ResumePositions.Entry> raw = positions.snapshot();
        assertEquals(1, raw.size());
        final String key = raw.keySet().iterator().next();
        assertEquals(ResumePositions.sha256Hex(FILE_URI), key);
        assertFalse(key.contains("storage"));
    }

    @Test
    public void migratesLegacyFileKeepingValuesAndOrder() throws Exception {
        final Map<String, Long> legacy = new LinkedHashMap<>();
        legacy.put("file:///storage/emulated/0/Movies/one.mp4", 1000L);
        legacy.put(DOC_A, 2000L);
        legacy.put("https://example.org/video.mp4?token=x", 3000L);

        final ResumePositions positions = read(legacyFile(legacy));

        assertTrue(positions.wasMigrated());
        assertEquals(3, positions.size());
        assertEquals(1000L, positions.get("file:///storage/emulated/0/Movies/one.mp4"));
        assertEquals(2000L, positions.get(DOC_A));
        assertEquals(3000L, positions.get("https://example.org/video.mp4?token=x"));

        final List<String> expectedOrder = new ArrayList<>();
        for (String uri : legacy.keySet())
            expectedOrder.add(ResumePositions.sha256Hex(uri));
        assertEquals(expectedOrder, mainKeys(positions));
        for (String key : positions.snapshot().keySet())
            assertTrue(ResumePositions.isAliasKey(key) || ResumePositions.isHashedKey(key));
    }

    @Test
    public void migrationIsIdempotent() throws Exception {
        final Map<String, Long> legacy = new LinkedHashMap<>();
        legacy.put(FILE_URI, 1000L);
        legacy.put(DOC_A, 2000L);

        final byte[] once = bytes(read(legacyFile(legacy)));
        final ResumePositions again = read(once);

        assertFalse(again.wasMigrated());
        assertArrayEquals(once, bytes(again));
        assertEquals(1000L, again.get(FILE_URI));
        assertEquals(2000L, again.get(DOC_A));
        assertEquals(2, again.size());
    }

    @Test
    public void migrationKeepsAlreadyMigratedEntryOnCollision() throws Exception {
        final ResumePositions current = empty();
        current.put(FILE_URI, 7000L);
        final Map<String, Object> mixed = new LinkedHashMap<>(current.snapshot());
        mixed.put(FILE_URI, 1L);
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final ObjectOutputStream os = new ObjectOutputStream(out);
        os.writeObject(new LinkedHashMap<>(mixed));
        os.flush();

        final ResumePositions positions = read(out.toByteArray());

        assertTrue(positions.wasMigrated());
        assertEquals(7000L, positions.get(FILE_URI));
        assertEquals(1, positions.size());
    }

    @Test
    public void readsEmptyAndForeignContentGracefully() throws Exception {
        final ResumePositions positions = read(legacyFile(new LinkedHashMap<String, Long>()));
        assertFalse(positions.wasMigrated());
        assertEquals(0, positions.size());
    }

    @Test
    public void contentTrailAliasFindsPositionThroughOtherUri() {
        final ResumePositions positions = empty();
        positions.put(DOC_A, 5000L);

        assertEquals(5000L, positions.get(DOC_B));
        final ResumePositions.Entry alias =
                positions.snapshot().get(ResumePositions.aliasKey("/document/primary:Movies/film.mp4".split(":")[1]));
        assertEquals(ResumePositions.sha256Hex(DOC_A), alias.link);
    }

    @Test
    public void exactMatchBeatsAliasAndNewestWinsAlias() {
        final ResumePositions positions = empty();
        positions.put(DOC_A, 5000L);
        positions.put(DOC_B, 9000L);

        assertEquals(5000L, positions.get(DOC_A));
        assertEquals(9000L, positions.get(DOC_B));
        assertEquals(9000L, positions.get("content://other.provider/document/primary%3AMovies%2Ffilm.mp4"));
    }

    @Test
    public void migratedContentEntryKeepsTrailAlias() throws Exception {
        final Map<String, Long> legacy = new LinkedHashMap<>();
        legacy.put(DOC_A, 5000L);

        final ResumePositions positions = read(legacyFile(legacy));

        assertEquals(5000L, positions.get(DOC_B));
    }

    @Test
    public void nonContentUrisGetNoAlias() {
        final ResumePositions positions = empty();
        positions.put(FILE_URI, 1L);
        positions.put("https://example.org/Movies/a.mp4", 2L);

        for (String key : positions.snapshot().keySet())
            assertFalse(ResumePositions.isAliasKey(key));
        assertNull(positions.snapshot().get(ResumePositions.aliasKey("Movies/a.mp4")));
    }

    @Test
    public void evictsOldestEntryTogetherWithItsAlias() {
        final ResumePositions positions = empty();
        positions.put(DOC_A, 1L);
        final String firstKey = ResumePositions.sha256Hex(DOC_A);
        final String firstAlias = positions.snapshot().get(firstKey).link;

        for (int i = 0; i < ResumePositions.MAX_ENTRIES + 1; i++)
            positions.put("file:///v/" + i + ".mp4", i);

        assertTrue(firstAlias.startsWith(ResumePositions.ALIAS_PREFIX));
        assertFalse(positions.snapshot().containsKey(firstKey));
        assertFalse(positions.snapshot().containsKey(firstAlias));
        assertEquals(0L, positions.get(DOC_A));
        assertEquals(0L, positions.get(DOC_B));
    }

    @Test
    public void capKeepsOldBehaviorOfAtMost101Entries() {
        final ResumePositions positions = empty();
        for (int i = 0; i < 300; i++) {
            positions.put("file:///v/" + i + ".mp4", i);
            assertTrue(positions.size() <= ResumePositions.MAX_ENTRIES + 1);
        }
        assertEquals(ResumePositions.MAX_ENTRIES + 1, positions.size());
        assertEquals(299L, positions.get("file:///v/299.mp4"));
        assertEquals(0L, positions.get("file:///v/0.mp4"));
        assertEquals(199L, positions.get("file:///v/199.mp4"));
    }

    @Test
    public void updatingExistingEntryKeepsItsPlaceInEvictionOrder() {
        final ResumePositions positions = empty();
        positions.put("file:///v/first.mp4", 1L);
        positions.put("file:///v/second.mp4", 2L);
        positions.put("file:///v/first.mp4", 11L);

        assertEquals(11L, positions.get("file:///v/first.mp4"));
        assertEquals(ResumePositions.sha256Hex("file:///v/first.mp4"), mainKeys(positions).get(0));
    }

    @Test
    public void evictingOldEntryKeepsAliasTakenOverByNewerEntry() {
        final ResumePositions positions = empty();
        positions.put(DOC_A, 1L);
        positions.put(DOC_B, 2L);
        for (int i = 0; i < ResumePositions.MAX_ENTRIES - 1; i++)
            positions.put("file:///v/" + i + ".mp4", i);
        // 101 entries now, the next put evicts DOC_A whose alias belongs to DOC_B by now
        positions.put("file:///v/last.mp4", 3L);

        assertFalse(positions.snapshot().containsKey(ResumePositions.sha256Hex(DOC_A)));
        // DOC_A is gone, but the shared trail alias still resolves to the newer DOC_B entry
        assertEquals(2L, positions.get(DOC_A));
        assertEquals(2L, positions.get(DOC_B));
        assertEquals(2L, positions.get("content://other.provider/document/primary%3AMovies%2Ffilm.mp4"));
    }

    @Test
    public void writeAndReadRoundTrip() throws Exception {
        final ResumePositions positions = empty();
        positions.put(FILE_URI, 123L);
        positions.put(DOC_A, 456L);

        final ResumePositions copy = read(bytes(positions));

        assertFalse(copy.wasMigrated());
        assertEquals(123L, copy.get(FILE_URI));
        assertEquals(456L, copy.get(DOC_B));
        assertEquals(positions.snapshot().keySet().toString(), copy.snapshot().keySet().toString());
    }
}
