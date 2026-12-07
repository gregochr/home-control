package org.gregochr.home.hue.catalogue;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.gregochr.home.hue.bridge.Light;

/**
 * How a room or zone was at one moment (PLAN 6.6): what each of its lights was doing, by the bridge's light id.
 *
 * @param at when the lights were read
 * @param lights each light's state, by the bridge's id; never shown
 */
public record Snapshot(Instant at, Map<String, LightSnapshot> lights) {

    /**
     * Checks the time and copies the lights.
     *
     * @param at when the lights were read
     * @param lights each light's state
     */
    public Snapshot {
        Objects.requireNonNull(at, "at");
        lights = Map.copyOf(lights);
    }

    /**
     * Takes a snapshot of the lights a group holds now.
     *
     * @param at when the lights were read
     * @param groupLightIds the bridge's ids of the group's lights
     * @param read every light the bridge reported
     * @return the snapshot; it holds only the group's lights the read included
     */
    public static Snapshot of(Instant at, Set<String> groupLightIds, List<Light> read) {
        Map<String, LightSnapshot> kept = new LinkedHashMap<>();
        for (Light light : read) {
            if (groupLightIds.contains(light.id())) {
                kept.put(light.id(), LightSnapshot.of(light));
            }
        }
        return new Snapshot(at, kept);
    }
}
