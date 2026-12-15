package org.gregochr.home.sonos.art;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import org.gregochr.home.sonos.device.ArtSourceKey;

/**
 * How many fetches may be running for one source at a time: one per speaker, one per outside host (ADR-0030,
 * ADR-0032). The map drops an entry when its last permit returns, so names an attacker chooses cannot make it grow.
 * It takes no clock and waits for nothing: a caller that cannot get a permit tries again or answers busy.
 */
final class SourceSlots {

    private final int perSource;
    private final Map<ArtSourceKey, Integer> held = new HashMap<>();

    /**
     * Creates the slots.
     *
     * @param perSource how many permits one source has
     * @throws IllegalArgumentException if it is below 1
     */
    SourceSlots(int perSource) {
        if (perSource < 1) {
            throw new IllegalArgumentException("perSource must be positive");
        }
        this.perSource = perSource;
    }

    /**
     * Takes a permit of a source if it has one free.
     *
     * @param key the source
     * @return true if taken; the caller must {@link #release} it
     */
    synchronized boolean tryAcquire(ArtSourceKey key) {
        Objects.requireNonNull(key, "key");
        int current = held.getOrDefault(key, 0);
        if (current >= perSource) {
            return false;
        }
        held.put(key, current + 1);
        return true;
    }

    /**
     * Returns a permit.
     *
     * @param key the source
     * @throws IllegalStateException if the source holds none
     */
    synchronized void release(ArtSourceKey key) {
        Integer current = held.get(key);
        if (current == null) {
            throw new IllegalStateException("No permit held for this source");
        }
        if (current == 1) {
            held.remove(key);
        } else {
            held.put(key, current - 1);
        }
    }

    /**
     * How many sources hold a permit now.
     *
     * @return the number of entries, 0 when every permit is back
     */
    synchronized int sources() {
        return held.size();
    }
}
