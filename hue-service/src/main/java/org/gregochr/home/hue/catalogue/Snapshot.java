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
     * What a read of the bridge's lights made of a group: the snapshot of the lights that could be read, and the
     * Hue ids of the group's lights that could not (the read lacked them, or they did not say whether they were
     * on). A snapshot is only worth keeping when none are unreadable.
     *
     * @param snapshot the lights that could be read
     * @param unreadable the Hue ids of the group's lights that could not, sorted; empty when the snapshot is whole
     */
    public record Capture(Snapshot snapshot, List<String> unreadable) {

        /**
         * Copies the ids.
         *
         * @param snapshot the lights that could be read
         * @param unreadable the ids of the lights that could not
         */
        public Capture {
            unreadable = List.copyOf(unreadable);
        }

        /**
         * Tells whether every light of the group could be read.
         *
         * @return true if none is unreadable
         */
        public boolean complete() {
            return unreadable.isEmpty();
        }
    }

    /**
     * Takes a snapshot of the lights a group holds now.
     *
     * @param at when the lights were read
     * @param groupLightIds the bridge's ids of the group's lights
     * @param read every light the bridge reported
     * @return the lights of the group that could be read, and the ones that could not
     */
    public static Capture capture(Instant at, Set<String> groupLightIds, List<Light> read) {
        Map<String, LightSnapshot> kept = new LinkedHashMap<>();
        for (Light light : read) {
            if (groupLightIds.contains(light.id())) {
                LightSnapshot.of(light).ifPresent(snapshot -> kept.put(light.id(), snapshot));
            }
        }
        List<String> unreadable = groupLightIds.stream().filter(id -> !kept.containsKey(id)).sorted().toList();
        return new Capture(new Snapshot(at, kept), unreadable);
    }
}
