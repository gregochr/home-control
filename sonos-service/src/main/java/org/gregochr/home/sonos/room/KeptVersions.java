package org.gregochr.home.sonos.room;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * What is kept of each version of a favourite the relay has taken a room with. The {@link #MOST} versions taken last
 * are kept per favourite. Dropping one only when no room holds, was sent, is owed or awaits it would have to be agreed
 * with every move in progress; a version is added only when a favourite's URI is edited and a room is then moved, so
 * {@code MOST} edits while one room still holds the oldest are not to be expected, and that room would then be given
 * the favourite as it is listed. Not thread safe: its owner locks.
 *
 * @param <V> what is kept
 */
final class KeptVersions<V> {

    static final int MOST = 8;

    private final Map<String, Map<String, V>> kept = new HashMap<>();

    void keep(RelayKey key, V value) {
        Map<String, V> versions = kept.computeIfAbsent(key.favouriteId(), id -> new LinkedHashMap<>());
        // Taken again, it is the newest again.
        versions.remove(key.version());
        versions.put(key.version(), value);
        if (versions.size() > MOST) {
            versions.remove(versions.keySet().iterator().next());
        }
    }

    /** Keeps what is given of the version of a favourite that its URI names. */
    void keep(String favouriteId, String favouriteUri, V value) {
        keep(RelayKey.of(favouriteId, favouriteUri), value);
    }

    Optional<V> get(RelayKey key) {
        return Optional.ofNullable(kept.getOrDefault(key.favouriteId(), Map.of()).get(key.version()));
    }
}
