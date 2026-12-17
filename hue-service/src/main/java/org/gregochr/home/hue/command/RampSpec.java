package org.gregochr.home.hue.command;

import java.util.Optional;
import java.util.Set;

import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.RampCommand;
import org.gregochr.home.platform.core.command.RampEffect;

/**
 * Starts a ramp on a room or zone (STEP-9 2.9). It is in the {@code lighting} family and depends on it, because it
 * reads the group's brightness when it runs: commands accepted before it run first, and it never supersedes any. It
 * makes no device call itself: its starter resolves and checks, and the queue installs the ramp it returns. It never
 * covers another command, and a ramp queued behind the one installed does not cancel it: the old ramp is replaced
 * only when the new one is installed.
 *
 * @param request the checked request
 */
public record RampSpec(RampRequest request) implements HueSpec, RampCommand {

    @Override
    public String name() {
        return "ramp";
    }

    @Override
    public Optional<CommandFamily> family() {
        return Optional.of(HueFamilyProjection.LIGHTING);
    }

    @Override
    public Set<CommandFamily> dependsOn() {
        return Set.of(HueFamilyProjection.LIGHTING);
    }

    @Override
    public boolean readsAtRunTime() {
        return true;
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return false;
    }

    @Override
    public RampEffect onRamp(CommandFamily rampFamily) {
        return RampEffect.NONE;
    }

    @Override
    public String rampKey() {
        return request.rampKey();
    }

    @Override
    public String fingerprint() {
        return request.fingerprint();
    }

    /** The ramp command changes no family value: {@code desired} shows the lights gliding, not the end value. */
    @Override
    public Object desired(Object before) {
        return before;
    }
}
