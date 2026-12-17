package org.gregochr.home.sonos.command;

import java.util.Optional;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.sonos.room.SonosKinds;

/**
 * The commands that change which group a room is in. They replace the room's {@code grouping} wholesale and apply
 * their result themselves: they re-read the topology and publish it before they succeed, so nothing settles after
 * them (docs/STEP-4.md, "Grouping never settles").
 */
public sealed interface GroupingSpec extends SonosSpec permits GroupSpec, UngroupSpec, GroupToggleSpec {

    /**
     * Makes the command that joins a room to another room's group.
     *
     * @param room the room that moves
     * @param to the room whose group it joins
     * @return the command
     */
    static GroupingSpec group(String room, String to) {
        return new GroupSpec(room, to);
    }

    /**
     * Makes the command that takes a room out of its group.
     *
     * @param room the room that leaves
     * @return the command
     */
    static GroupingSpec ungroup(String room) {
        return new UngroupSpec(room);
    }

    /**
     * Makes the command that joins a room to another's group, or leaves it if it is in that group already.
     *
     * @param room the room that moves
     * @param to the room whose group it joins or leaves
     * @return the command
     */
    static GroupingSpec toggle(String room, String to) {
        return new GroupToggleSpec(room, to);
    }

    @Override
    default Optional<CommandFamily> family() {
        return Optional.of(SonosKinds.GROUPING);
    }

    @Override
    default boolean settlesOnApply() {
        return true;
    }
}
