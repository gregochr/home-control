package org.gregochr.home.sonos.command;

import java.util.List;

import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.sonos.room.GroupingValue;

/**
 * Leaves the group: the room ends up alone and coordinating itself. It covers every earlier grouping command.
 *
 * @param room this room's key
 */
public record UngroupSpec(String room) implements GroupingSpec {

    @Override
    public String name() {
        return "ungroup";
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return earlier instanceof GroupingSpec;
    }

    @Override
    public Object desired(Object before) {
        return new GroupingValue(room, List.of(room));
    }
}
