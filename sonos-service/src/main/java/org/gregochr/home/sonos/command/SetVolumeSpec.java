package org.gregochr.home.sonos.command;

import java.util.Optional;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.room.VolumeValue;

/**
 * Sets one room's volume. It replaces the room's volume wholesale, so it covers an earlier set and an earlier ramp
 * command still waiting; it is never stale.
 *
 * @param requested the volume the caller asked for
 * @param cap the room's volume cap when the command was accepted
 */
public record SetVolumeSpec(int requested, int cap) implements SonosSpec {

    @Override
    public String name() {
        return "set-volume";
    }

    @Override
    public Optional<CommandFamily> family() {
        return Optional.of(SonosKinds.VOLUME);
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return earlier instanceof SetVolumeSpec || earlier instanceof RampSpec;
    }

    @Override
    public Object desired(Object before) {
        return new VolumeValue(clamped());
    }

    /**
     * The volume that is really set: the one asked for, capped.
     *
     * @return the volume
     */
    public int clamped() {
        return Math.min(requested, cap);
    }
}
