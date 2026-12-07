package org.gregochr.home.sonos.command;

import java.util.List;
import java.util.Set;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.sonos.room.GroupingValue;
import org.gregochr.home.sonos.room.SonosKinds;

/**
 * Joins the default coordinator's group, or leaves it if the room is already in it. The executor decides from its
 * own fresh read under the topology write lock, never from {@code before}, which could be a long wait old; the spec's
 * desired value is only a projection for the state shown meanwhile. It reads at run time, so it depends on its own
 * family, covers nothing and never combines: a pair does not cancel, because where it ends depends on the group.
 *
 * @param room this room's key
 * @param defaultCoordinator the key of the default coordinator's room, fixed when the command was accepted
 */
public record GroupToggleSpec(String room, String defaultCoordinator) implements GroupingSpec {

    @Override
    public String name() {
        return "group-toggle";
    }

    @Override
    public Set<CommandFamily> dependsOn() {
        return Set.of(SonosKinds.GROUPING);
    }

    @Override
    public boolean readsAtRunTime() {
        return true;
    }

    /**
     * The ungroup value if the room is in a group of more than one that holds the default coordinator's room, else
     * the group value with the default as the room to join; null if the state before is unknown.
     */
    @Override
    public Object desired(Object before) {
        if (!(before instanceof GroupingValue current)) {
            return null;
        }
        if (current.members().size() > 1 && current.members().contains(defaultCoordinator)) {
            return new GroupingValue(room, List.of(room));
        }
        return new GroupingValue(null, List.of(room, defaultCoordinator).stream().sorted().toList());
    }
}
