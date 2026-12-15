package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.Optional;

import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;

/**
 * Turns everything off through the bridge's home group, queued on {@code bridge/home}. It is the only command of its
 * family, covers earlier all-offs, and when it starts it supersedes the lighting commands queued on every group
 * before it (see {@code AllOffRunner}).
 *
 * @param transitionMs the fade in milliseconds, or null for none
 */
public record AllOffSpec(Integer transitionMs) implements HueSpec {

    @Override
    public String name() {
        return "all-off";
    }

    @Override
    public Optional<CommandFamily> family() {
        return Optional.of(HueFamilyProjection.ALL_OFF);
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return earlier instanceof AllOffSpec;
    }

    @Override
    public Optional<Duration> settleTimeout() {
        return HueSpec.settleAfter(transitionMs);
    }

    @Override
    public Object desired(Object before) {
        return Lighting.ofOn(false);
    }
}
