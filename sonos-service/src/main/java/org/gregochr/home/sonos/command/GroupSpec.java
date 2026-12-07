package org.gregochr.home.sonos.command;

import java.util.List;

import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.sonos.room.GroupingValue;

/**
 * Joins the group of another room. A pure command cannot know the whole group a join will make, so its desired
 * value is a subset: this room and the room it joins, with no particular coordinator. It covers every earlier
 * grouping command, because a later regroup replaces whatever an earlier one wanted.
 *
 * @param room this room's key
 * @param to the key of the room whose group to join
 */
public record GroupSpec(String room, String to) implements GroupingSpec {

    @Override
    public String name() {
        return "group";
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return earlier instanceof GroupingSpec;
    }

    @Override
    public Object desired(Object before) {
        return new GroupingValue(null, List.of(room, to).stream().sorted().toList());
    }
}
