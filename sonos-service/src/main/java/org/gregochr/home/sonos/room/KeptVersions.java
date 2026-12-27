package org.gregochr.home.sonos.room;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * What is kept of each version of a favourite. The {@link #MOST} versions kept last are kept per favourite. Where the
 * caller says which versions are wanted (the relay's directory, for the names rooms are on or were given, and the
 * copies they are given back), a wanted one is not dropped; else the oldest goes, which a room holding it through
 * {@code MOST} edits would notice by being given the favourite as it is listed. The same bound holds for any other
 * note made of each version.
 *
 * @param <V> what is kept
 */
public final class KeptVersions<V> {

    static final int MOST = 8;

    private final Map<String, Map<String, V>> kept = new HashMap<>();

    /**
     * Keeps what is given of a version, dropping the one kept longest if there are too many.
     *
     * @param key the favourite and its version
     * @param value what to keep
     */
    public void keep(RelayKey key, V value) {
        keep(key, value, never -> false);
    }

    /**
     * As {@link #keep(RelayKey, Object)}, but the one dropped is the oldest that is not wanted. If every other is
     * wanted, none is dropped: they are bounded by the rooms that want them.
     *
     * @param key the favourite and its version
     * @param value what to keep
     * @param wanted whether a version must stay
     */
    synchronized void keep(RelayKey key, V value, Predicate<RelayKey> wanted) {
        put(key.favouriteId(), key.version(), value,
            version -> wanted.test(new RelayKey(key.favouriteId(), version)));
    }

    /**
     * Keeps a note of a station or of a favourite's version.
     *
     * @param key what the note is of
     * @param value what to keep
     */
    public void keep(NoteKey key, V value) {
        put(key.station(), key.version(), value, never -> false);
    }

    private synchronized void put(String group, String version, V value, Predicate<String> wanted) {
        Map<String, V> versions = kept.computeIfAbsent(group, id -> new LinkedHashMap<>());
        // Taken again, it is the newest again.
        versions.remove(version);
        versions.put(version, value);
        if (versions.size() > MOST) {
            versions.keySet().stream().filter(old -> !old.equals(version) && !wanted.test(old))
                .findFirst().ifPresent(versions::remove);
        }
    }

    /**
     * Keeps what is given of the version of a favourite that its URI names.
     *
     * @param favouriteId the favourite's hashed id
     * @param favouriteUri the favourite's own URI
     * @param value what to keep
     */
    public void keep(String favouriteId, String favouriteUri, V value) {
        keep(RelayKey.of(favouriteId, favouriteUri), value);
    }

    /**
     * What is kept of a version.
     *
     * @param key the favourite and its version
     * @return it, or empty
     */
    public Optional<V> get(RelayKey key) {
        return find(key.favouriteId(), key.version());
    }

    /**
     * What is kept under a note's key.
     *
     * @param key what the note is of
     * @return it, or empty
     */
    public Optional<V> get(NoteKey key) {
        return find(key.station(), key.version());
    }

    private synchronized Optional<V> find(String group, String version) {
        return Optional.ofNullable(kept.getOrDefault(group, Map.of()).get(version));
    }
}
