package org.gregochr.home.hue.catalogue;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import org.gregochr.home.platform.core.ResourceKind;

/**
 * The owner's pins: for each kind, a key mapped to the {@code id} of the resource that must hold it
 * ({@link HueIds}). A pinned key replaces the derived one, so a pin also renames. Build it with
 * {@link PinRules}, which checks every rule.
 *
 * @param rooms room key to id
 * @param zones zone key to id
 * @param scenes scene key to id
 * @param lights light key to id
 */
public record Pins(Map<String, String> rooms, Map<String, String> zones, Map<String, String> scenes,
        Map<String, String> lights) {

    /** No pins. */
    public static final Pins NONE = new Pins(Map.of(), Map.of(), Map.of(), Map.of());

    /**
     * Copies the maps, in order.
     *
     * @param rooms room key to id
     * @param zones zone key to id
     * @param scenes scene key to id
     * @param lights light key to id
     * @throws NullPointerException if a map is null
     */
    public Pins {
        rooms = copy(rooms);
        zones = copy(zones);
        scenes = copy(scenes);
        lights = copy(lights);
    }

    /**
     * Returns one kind's pins.
     *
     * @param kind rooms, zones, scenes or lights
     * @return key to id; empty for any other kind
     */
    public Map<String, String> of(ResourceKind kind) {
        if (HueKinds.ROOMS.equals(kind)) {
            return rooms;
        }
        if (HueKinds.ZONES.equals(kind)) {
            return zones;
        }
        if (HueKinds.SCENES.equals(kind)) {
            return scenes;
        }
        return HueKinds.LIGHTS.equals(kind) ? lights : Map.of();
    }

    private static Map<String, String> copy(Map<String, String> pins) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(pins, "pins")));
    }
}
