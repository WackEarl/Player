package com.brouken.player;

import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Remembered playback positions, keyed by hashes instead of plain URIs.
 *
 * Main entries use the key SHA-256 (lowercase hex) of the media URI string. Content URIs also get
 * an alias entry "t:" + SHA-256 of the trail path, so the same document opened through another
 * content URI still finds its position. An alias only points to its main entry (via
 * {@link Entry#link}) and is removed together with it. The hash has no secret.
 *
 * Files written by older versions (plain URI strings mapped to Long) are migrated on read.
 * Insertion order is kept, so the oldest entry is still the first one evicted.
 */
final class ResumePositions {
    static final int MAX_ENTRIES = 100;
    static final String ALIAS_PREFIX = "t:";

    private static final Pattern HASHED_KEY = Pattern.compile("^[0-9a-f]{64}$");
    private static final char[] HEX_DIGITS = "0123456789abcdef".toCharArray();

    /** Returns the trail path of a content URI string, or null if there is no usable trail. */
    interface TrailResolver {
        String trail(String uriString);
    }

    /**
     * Serialized value. Main entry: [position] and the alias key (or null) in [link].
     * Alias entry: [link] is the key of the main entry, [position] is unused.
     * Keep this class and its serialVersionUID stable, it is part of the file format.
     */
    static final class Entry implements Serializable {
        private static final long serialVersionUID = 1L;

        final long position;
        final String link;

        Entry(long position, String link) {
            this.position = position;
            this.link = link;
        }
    }

    private final LinkedHashMap<String, Entry> map = new LinkedHashMap<>();
    private final TrailResolver trailResolver;
    private boolean migrated;

    ResumePositions(TrailResolver trailResolver) {
        this.trailResolver = trailResolver;
    }

    /** True if reading changed the stored format, so the file should be written again. */
    boolean wasMigrated() {
        return migrated;
    }

    /** Number of remembered videos, aliases not counted. */
    int size() {
        int count = 0;
        for (String key : map.keySet()) {
            if (!isAliasKey(key))
                count++;
        }
        return count;
    }

    /** Stored position of the URI, falling back to the trail alias for content URIs, else 0. */
    long get(String uriString) {
        final Entry entry = map.get(sha256Hex(uriString));
        if (entry != null)
            return entry.position;

        final String trail = trailResolver.trail(uriString);
        if (trail != null) {
            final Entry alias = map.get(aliasKey(trail));
            if (alias != null && alias.link != null) {
                final Entry target = map.get(alias.link);
                if (target != null)
                    return target.position;
            }
        }
        return 0L;
    }

    void put(String uriString, long position) {
        while (size() > MAX_ENTRIES)
            removeOldest();
        putEntry(uriString, position);
    }

    private void putEntry(String uriString, long position) {
        final String key = sha256Hex(uriString);
        final String trail = trailResolver.trail(uriString);
        final String aliasKey = trail != null ? aliasKey(trail) : null;
        map.put(key, new Entry(position, aliasKey));
        if (aliasKey != null)
            map.put(aliasKey, new Entry(0L, key));
    }

    private void removeOldest() {
        String oldest = null;
        for (String key : map.keySet()) {
            if (!isAliasKey(key)) {
                oldest = key;
                break;
            }
        }
        if (oldest == null) {
            map.clear();
            return;
        }
        final Entry removed = map.remove(oldest);
        if (removed != null && removed.link != null) {
            // The alias may have been taken over by a newer entry with the same trail.
            final Entry alias = map.get(removed.link);
            if (alias != null && oldest.equals(alias.link))
                map.remove(removed.link);
        }
    }

    void write(OutputStream out) throws IOException {
        final ObjectOutputStream os = new ObjectOutputStream(out);
        os.writeObject(map);
        os.flush();
    }

    /** Reads a positions file in the current or the legacy format. Unusable entries are dropped. */
    static ResumePositions read(InputStream in, TrailResolver trailResolver)
            throws IOException, ClassNotFoundException {
        final ObjectInputStream is = new ObjectInputStream(in);
        final Object raw = is.readObject();
        final ResumePositions result = new ResumePositions(trailResolver);
        if (!(raw instanceof Map))
            return result;

        for (Map.Entry<?, ?> item : ((Map<?, ?>) raw).entrySet()) {
            if (!(item.getKey() instanceof String))
                continue;
            final String key = (String) item.getKey();
            final Object value = item.getValue();

            if (isAliasKey(key) || isHashedKey(key)) {
                if (value instanceof Entry) {
                    result.map.put(key, (Entry) value);
                } else if (value instanceof Number && !isAliasKey(key)) {
                    result.map.put(key, new Entry(((Number) value).longValue(), null));
                    result.migrated = true;
                }
            } else if (value instanceof Number) {
                // Legacy: plain URI string. A newer entry with the same hash wins.
                result.migrated = true;
                if (!result.map.containsKey(sha256Hex(key)))
                    result.putEntry(key, ((Number) value).longValue());
            } else {
                result.migrated = true;
            }
        }
        return result;
    }

    static boolean isAliasKey(String key) {
        return key.startsWith(ALIAS_PREFIX);
    }

    static boolean isHashedKey(String key) {
        return HASHED_KEY.matcher(key).matches();
    }

    static String aliasKey(String trail) {
        return ALIAS_PREFIX + sha256Hex(trail);
    }

    static String sha256Hex(String value) {
        final byte[] digest;
        try {
            digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        final char[] chars = new char[digest.length * 2];
        for (int i = 0; i < digest.length; i++) {
            final int b = digest[i] & 0xFF;
            chars[i * 2] = HEX_DIGITS[b >>> 4];
            chars[i * 2 + 1] = HEX_DIGITS[b & 0x0F];
        }
        return new String(chars);
    }

    /** Test helper: copy of the raw map in storage order. */
    Map<String, Entry> snapshot() {
        return new LinkedHashMap<>(map);
    }
}
