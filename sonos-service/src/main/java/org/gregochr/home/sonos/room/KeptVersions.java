package org.gregochr.home.sonos.room;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * What is kept of each version of a favourite the relay has taken a room with. The {@link #MOST} versions taken last
 * are kept per favourite. Dropping one only when no room holds, was sent, is owed or awaits it would have to be agreed
 * with every move in progress; a version is added only when a favourite's URI is edited and a room is then moved, so
 * {@code MOST} edits while one room still holds the oldest are not to be expected, and that room would then be given
 * the favourite as it is listed. The same bound holds for any other note made of each version.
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
        Map<String, V> versions = kept.computeIfAbsent(key.favouriteId(), id -> new LinkedHashMap<>());
        // Taken again, it is the newest again.
        versions.remove(key.version());
        versions.put(key.version(), value);
        if (versions.size() > MOST) {
            versions.keySet().stream()
                .filter(version -> !version.equals(key.version())
                    && !wanted.test(new RelayKey(key.favouriteId(), version)))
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
    public synchronized Optional<V> get(RelayKey key) {
        return Optional.ofNullable(kept.getOrDefault(key.favouriteId(), Map.of()).get(key.version()));
    }
}
