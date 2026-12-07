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

    @Override
    default Optional<CommandFamily> family() {
        return Optional.of(SonosKinds.GROUPING);
    }

    @Override
    default boolean settlesOnApply() {
        return true;
    }
}
