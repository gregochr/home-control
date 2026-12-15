package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.Optional;

import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;

/**
 * Turns a room or zone off. Once the lights are off nothing else matters, so it covers every earlier lighting
 * command, and it never combines with anything. A {@code light} with {@code on: false} is this command.
 *
 * @param transitionMs the fade in milliseconds, or null for none
 */
public record OffSpec(Integer transitionMs) implements HueSpec {

    @Override
    public String name() {
        return "off";
    }

    @Override
    public Optional<CommandFamily> family() {
        return Optional.of(HueFamilyProjection.LIGHTING);
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return true;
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
