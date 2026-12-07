package org.gregochr.home.sonos.room;

import java.util.List;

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
}
