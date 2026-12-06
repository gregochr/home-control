package org.gregochr.home.hue.bridge;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * An immutable picture of the bridge's rooms, zones, scenes and lights at one moment. Each batch of changes makes a
 * new view and publishes it, so a reader never locks and never sees half a batch.
 */
public final class CacheView {

    private static final CacheView EMPTY = new CacheView(new Contents(List.of(), List.of(), List.of(), List.of(),
        Map.of(), Map.of(), null));

    private static final String BRIDGE_HOME = "bridge_home";

    private final Contents contents;

    /**
     * What a view holds, gathered so that building one takes a single argument.
     *
     * @param rooms the rooms
     * @param zones the zones
     * @param scenes the scenes
     * @param lights the lights
     * @param groupedByOwner each grouped light, by the id of the room, zone or home that owns it
     * @param lightsByGroup the ids of each room's and zone's lights
     * @param bridge the bridge, or null if the read had none
     */
    record Contents(List<Room> rooms, List<Zone> zones, List<Scene> scenes, List<Light> lights,
            Map<String, GroupedLight> groupedByOwner, Map<String, Set<String>> lightsByGroup,
            BridgeResource bridge) {
    }

    CacheView(Contents contents) {
        this.contents = contents;
    }

    /**
     * Returns the view of a bridge that has not been read yet.
     *
     * @return an empty view
     */
    public static CacheView empty() {
        return EMPTY;
    }

    /**
     * Returns the rooms.
     *
     * @return the rooms, in the order the bridge listed them
     */
    public List<Room> rooms() {
        return contents.rooms();
    }

    /**
     * Returns the zones.
     *
     * @return the zones
     */
    public List<Zone> zones() {
        return contents.zones();
    }

    /**
     * Returns the scenes.
     *
     * @return the scenes
     */
    public List<Scene> scenes() {
        return contents.scenes();
    }

    /**
     * Returns the lights.
     *
     * @return the lights
     */
    public List<Light> lights() {
        return contents.lights();
    }

    /**
     * Finds the grouped light of a room, a zone or the whole home.
     *
     * @param ownerId the owner's Hue id
     * @return its grouped light, or empty if it has none
     */
    public Optional<GroupedLight> groupedLight(String ownerId) {
        return Optional.ofNullable(contents.groupedByOwner().get(ownerId));
    }

    /**
     * Finds the grouped light of the whole home: the one whose owner is the bridge's {@code bridge_home}.
     *
     * @return the home's grouped light, or empty before the first full read or if the bridge reports none
     */
    public Optional<GroupedLight> homeGroupedLight() {
        return contents.groupedByOwner().values().stream()
            .filter(grouped -> grouped.owner() != null && BRIDGE_HOME.equals(grouped.owner().rtype()))
            .findFirst();
    }

    /**
     * Finds the lights in a room or zone. A room's children are devices, whose services include the lights; a
     * zone's children are lights.
     *
     * @param groupId the room's or zone's Hue id
     * @return the ids of its lights; empty for an unknown group
     */
    public Set<String> lightsOf(String groupId) {
        return contents.lightsByGroup().getOrDefault(groupId, Set.of());
    }

    /**
     * Returns the bridge resource.
     *
     * @return the bridge, or empty before the first full read
     */
    public Optional<BridgeResource> bridge() {
        return Optional.ofNullable(contents.bridge());
    }
}
