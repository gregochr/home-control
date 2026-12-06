package org.gregochr.home.hue.catalogue;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.gregochr.home.platform.core.ResourceId;

/**
 * Which groups overlap (PLAN 6.2): two rooms or zones overlap if their light sets intersect, and {@code bridge/home}
 * overlaps everything. A command that succeeds on one group changes what every overlapping group's state shows, so
 * the executor clears the settling values of all of them.
 *
 * @param overlaps for each group, the other resources it overlaps
 * @param everyGroup every room and zone, which is what {@code bridge/home} overlaps
 */
public record OverlapMap(Map<ResourceId, Set<ResourceId>> overlaps, Set<ResourceId> everyGroup) {

    /** No groups, so no overlaps. */
    public static final OverlapMap NONE = new OverlapMap(Map.of(), Set.of());

    /**
     * Copies the parts.
     *
     * @param overlaps for each group, the other resources it overlaps
     * @param everyGroup every room and zone
     */
    public OverlapMap {
        overlaps = Map.copyOf(overlaps);
        everyGroup = Set.copyOf(everyGroup);
    }

    /**
     * Builds the map from the groups that have a key.
     *
     * @param groups every room and zone with a key
     * @return the map
     */
    public static OverlapMap of(List<Catalogue.Group> groups) {
        Map<ResourceId, Set<ResourceId>> found = new HashMap<>();
        for (Catalogue.Group group : groups) {
            Set<ResourceId> others = new HashSet<>();
            others.add(HueKinds.HOME);
            for (Catalogue.Group other : groups) {
                boolean sameGroup = other.resource().equals(group.resource());
                if (!sameGroup && !Collections.disjoint(group.lightIds(), other.lightIds())) {
                    others.add(other.resource());
                }
            }
            found.put(group.resource(), others);
        }
        Set<ResourceId> all = new HashSet<>();
        groups.forEach(group -> all.add(group.resource()));
        return new OverlapMap(found, all);
    }

    /**
     * Returns what a resource overlaps, never the resource itself.
     *
     * @param resource a room, a zone or {@code bridge/home}
     * @return the overlapping resources; empty for anything else
     */
    public Set<ResourceId> of(ResourceId resource) {
        if (HueKinds.HOME.equals(resource)) {
            return everyGroup;
        }
        return overlaps.getOrDefault(resource, Set.of());
    }
}
