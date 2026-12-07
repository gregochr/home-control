package org.gregochr.home.sonos.command;

import java.util.Set;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.sonos.room.SonosKinds;

/**
 * Sets every room of the room's group to one volume, each capped at its own maximum. It has no family (it writes
 * other rooms' volume, so it supersedes their queued sets itself), depends on grouping, and is never stale.
 *
 * @param requested the volume the caller asked for
 */
public record GroupVolumeSpec(int requested) implements SonosSpec {

    @Override
    public String name() {
        return "group-volume";
    }

    @Override
    public Set<CommandFamily> dependsOn() {
        return Set.of(SonosKinds.GROUPING);
    }
}
