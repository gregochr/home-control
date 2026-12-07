package org.gregochr.home.sonos.device;

import java.util.List;

/**
 * A group of rooms playing together.
 *
 * @param coordinator the player that runs the group, or null if its address could not be accepted
 * @param members the rooms in the group, in the order the speaker listed them
 */
public record Group(PlayerId coordinator, List<PlayerId> members) {

    /**
     * Copies the members.
     *
     * @throws NullPointerException if the members are null
     */
    public Group {
        members = List.copyOf(members);
    }
}
