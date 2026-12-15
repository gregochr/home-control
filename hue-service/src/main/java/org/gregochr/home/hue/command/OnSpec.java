package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.Optional;

import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.command.Combination;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;

/**
 * Turns a room or zone on. It covers earlier {@code on} and {@code off}. Next to a queued {@code light} it
 * combines into one {@code light} with {@code on: true}, taking only this command's transition: a fade the caller
 * did not ask for is never inherited.
 *
 * @param transitionMs the fade in milliseconds, or null for none
 */
public record OnSpec(Integer transitionMs) implements HueSpec {

    @Override
    public String name() {
        return "on";
    }

    @Override
    public Optional<CommandFamily> family() {
        return Optional.of(HueFamilyProjection.LIGHTING);
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return earlier instanceof OnSpec || earlier instanceof OffSpec;
    }

    @Override
    public Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
        if (earlierAdjacent instanceof LightSpec light) {
            return Optional.of(new Combination.Merged(new LightSpec(true, light.brightness(), light.mirek(),
                transitionMs)));
        }
        return Optional.empty();
    }

    @Override
    public Optional<Duration> settleTimeout() {
        return HueSpec.settleAfter(transitionMs);
    }

    @Override
    public Object desired(Object before) {
        return Lighting.ofOn(true);
    }
}
