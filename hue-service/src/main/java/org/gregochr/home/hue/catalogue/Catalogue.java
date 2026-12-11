package org.gregochr.home.hue.catalogue;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;

/**
 * Every room, zone, scene and light the bridge has, with the key each one answers to (STEP-3, "The catalogue and the
 * overlap map"). It is immutable and rebuilt, whole, from each new view of the bridge. Two catalogues are equal
 * exactly when nothing a client could see differs: the keys, the names, a scene's group and level, a light's
 * membership and the unresolved list.
 *
 * <p>The records carry the bridge's own ids, which only the service's own code may read; the API shows
 * {@link CatalogueBody} instead.
 *
 * @param rooms the rooms that have a key, sorted by key
 * @param zones the zones that have a key, sorted by key
 * @param scenes the scenes that have a key, sorted by key
 * @param lights the lights that have a key, sorted by key
 * @param unresolved what has no usable key, and the pins that matched nothing
 * @param overlap which groups share lights
 * @param homeGroupedLightId the bridge's id of the whole home's grouped light, or null if it has none; never shown
 */
public record Catalogue(List<Group> rooms, List<Group> zones, List<SceneEntry> scenes, List<LightEntry> lights,
        List<Unresolved> unresolved, OverlapMap overlap, String homeGroupedLightId) {

    /** The catalogue of a bridge that has not been read yet. */
    public static final Catalogue EMPTY = new Catalogue(List.of(), List.of(), List.of(), List.of(), List.of(),
        OverlapMap.NONE, null);

    /**
     * A room or a zone.
     *
     * @param kind rooms or zones
     * @param key its key
     * @param id its opaque id ({@link HueIds})
     * @param hueId the bridge's own id; never shown
     * @param name its name, already cleaned
     * @param groupedLightId the bridge's id of its grouped light, or null if it has none; never shown
     * @param lightIds the bridge's ids of its lights, never shown
     * @param lights the keys of its lights that have one, sorted
     * @param pinned true if its key came from a pin
     */
    public record Group(ResourceKind kind, ResourceKey key, String id, String hueId, String name,
            String groupedLightId, Set<String> lightIds, List<String> lights, boolean pinned) {

        /**
         * Returns the group's resource.
         *
         * @return the resource of this room or zone
         */
        public ResourceId resource() {
            return HueKinds.group(kind, key);
        }
    }

    /**
     * A scene: a catalogue entry with no state of its own, recalled through its group.
     *
     * @param key its key, {@code <group key>_<scene key>} unless pinned
     * @param id its opaque id
     * @param hueId the bridge's own id; never shown
     * @param name its name, already cleaned
     * @param group the room or zone it belongs to
     * @param level the mean brightness of its actions, or null if it has none to average
     * @param pinned true if its key came from a pin
     */
    public record SceneEntry(ResourceKey key, String id, String hueId, String name, ResourceId group,
            Double level, boolean pinned) {
    }

    /**
     * A light: a catalogue entry only, with no queue and no state in v1.
     *
     * @param key its key
     * @param id its opaque id
     * @param hueId the bridge's own id; never shown
     * @param name its name, already cleaned
     * @param groups the rooms and zones that hold it, as paths such as {@code rooms/front_room}, sorted
     * @param capabilities what it can do: dimming, colour_temperature, colour, gradient, effects
     * @param pinned true if its key came from a pin
     */
    public record LightEntry(ResourceKey key, String id, String hueId, String name, List<ResourceId> groups,
            List<String> capabilities, boolean pinned) {
    }

    /**
     * A resource with no usable key, or a pin that matched no resource.
     *
     * @param kind the kind's name, such as {@code scenes}
     * @param id the resource's opaque id (for a pin, the id it names)
     * @param reason {@code collision}, {@code no-key}, {@code no-group} or {@code pin-unmatched}
     * @param key the pinned key, for {@code pin-unmatched} only; null otherwise
     */
    public record Unresolved(String kind, String id, String reason, String key) {

        /**
         * Describes the entry for {@code bridge/home}'s list: {@code <kind>/<id>}, or {@code <kind>/<key>} for a
         * pin that matched nothing.
         *
         * @return the text
         */
        public String label() {
            return kind + "/" + (key == null ? id : key);
        }
    }

    /**
     * Finds a room or zone.
     *
     * @param resource the resource
     * @return the group, or empty if it has no key now (it may have left the bridge)
     */
    public Optional<Group> group(ResourceId resource) {
        List<Group> candidates;
        if (HueKinds.ROOMS.equals(resource.kind())) {
            candidates = rooms;
        } else if (HueKinds.ZONES.equals(resource.kind())) {
            candidates = zones;
        } else {
            return Optional.empty();
        }
        return candidates.stream().filter(group -> group.key().equals(resource.key())).findFirst();
    }

    /**
     * Finds a scene.
     *
     * @param key the scene's key
     * @return the scene, or empty if there is none with that key
     */
    public Optional<SceneEntry> scene(ResourceKey key) {
        return scenes.stream().filter(scene -> scene.key().equals(key)).findFirst();
    }

    /**
     * Finds a light by the bridge's own id.
     *
     * @param hueId the bridge's id of the light
     * @return the light, or empty if it has no key now (it may have left the bridge)
     */
    public Optional<LightEntry> lightByHueId(String hueId) {
        return lights.stream().filter(light -> light.hueId().equals(hueId)).findFirst();
    }

    /**
     * Returns every room and zone.
     *
     * @return the rooms, then the zones
     */
    public List<Group> groups() {
        return Stream.concat(rooms.stream(), zones.stream()).toList();
    }
}
