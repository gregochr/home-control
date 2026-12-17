package org.gregochr.home.sonos.command;

import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.RampCommand;
import org.gregochr.home.platform.core.command.RampEffect;
import org.gregochr.home.sonos.room.SonosKinds;

/**
 * Ramps one room's volume (docs/STEP-9.md 2.1). It is a volume command that never goes stale and replaces nothing by
 * itself: it starts a ramp when it runs, and the ramp's points do the writing. It reads the room's volume when it
 * runs, so it is judged against what the room has then.
 *
 * @param request the checked request
 */
public record RampSpec(RampRequest request) implements SonosSpec, RampCommand {

    @Override
    public String name() {
        return "ramp";
    }

    @Override
    public String rampKey() {
        return request.rampKey();
    }

    @Override
    public String fingerprint() {
        return request.fingerprint();
    }

    @Override
    public Optional<CommandFamily> family() {
        return Optional.of(SonosKinds.VOLUME);
    }

    @Override
    public Set<CommandFamily> dependsOn() {
        return Set.of(SonosKinds.VOLUME, SonosKinds.GROUPING);
    }

    @Override
    public boolean readsAtRunTime() {
        return true;
    }

    @Override
    public RampEffect onRamp(CommandFamily ramping) {
        return RampEffect.NONE;
    }
}
