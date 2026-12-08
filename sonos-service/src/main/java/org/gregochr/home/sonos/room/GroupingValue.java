package org.gregochr.home.sonos.room;

import java.util.List;
import java.util.Optional;

import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;

/**
 * The {@code grouping} family's value. As a desired value it is a subset: a pure command cannot know the whole
 * group a join will make, so {@code group(to=X)} wants {@code members: [self, X]} and no particular coordinator.
 *
 * @param coordinator the group's coordinator key, or null for "whichever it turns out to be"
 * @param members the room keys that must be in the group
 */
public record GroupingValue(String coordinator, List<String> members) {

    /**
     * Copies the members.
     *
     * @throws NullPointerException if they are null
     */
    public GroupingValue {
        members = List.copyOf(members);
    }

    /**
     * A room's grouping as a topology has it: the coordinator's key (null if the coordinator has none) and the keys
     * of every room of the group, sorted. A room in no group is alone. A player with no key is left out.
     *
     * @param catalogue the catalogue that gives each player its key
     * @param topology the topology, or null before the first read
     * @param player the room's player
     * @return the grouping
     */
    public static GroupingValue of(Catalogue catalogue, Topology topology, PlayerId player) {
        Optional<Group> group = topology == null ? Optional.empty() : topology.groupOf(player);
        PlayerId coordinator = group.map(Group::coordinator).orElse(player);
        List<PlayerId> members = group.map(Group::members).orElse(List.of(player));
        return new GroupingValue(catalogue.roomOf(coordinator).map(entry -> entry.key().value()).orElse(null),
            members.stream().flatMap(member -> catalogue.roomOf(member).stream())
                .map(entry -> entry.key().value()).sorted().toList());
    }
}
