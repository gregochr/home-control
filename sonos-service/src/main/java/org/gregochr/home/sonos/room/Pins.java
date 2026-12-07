package org.gregochr.home.sonos.room;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Keys the owner pinned to a device's hashed id, as {@code key -> id}.
 *
 * @param rooms pinned room keys
 * @param favourites pinned favourite keys
 */
public record Pins(Map<String, String> rooms, Map<String, String> favourites) {

    /** No pins. */
    public static final Pins NONE = new Pins(Map.of(), Map.of());

    /**
     * Copies the maps.
     *
     * @throws NullPointerException if a map is null
     */
    public Pins {
        rooms = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(rooms, "rooms")));
        favourites = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(favourites,
            "favourites")));
    }
}
