package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.command.Combination;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;

/**
 * Flips a room or zone: it reads the lighting state when it starts ({@code desired} if there is one, else
 * {@code reported}), so it depends on its own family and never supersedes anything. Two toggles queued side by
 * side cancel out, even on a partly lit room (AGENTS.md: a double press is "no change").
 *
 * @param transitionMs the fade in milliseconds, or null for none
 */
public record ToggleSpec(Integer transitionMs) implements HueSpec {

    @Override
    public String name() {
        return "toggle";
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
    public Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
        return earlierAdjacent instanceof ToggleSpec ? Optional.of(new Combination.CancelOut()) : Optional.empty();
    }

    @Override
    public Optional<Duration> settleTimeout() {
        return HueSpec.settleAfter(transitionMs);
    }

    @Override
    public Object desired(Object before) {
        return Lighting.ofOn(!Boolean.TRUE.equals(Lighting.from(before).on()));
    }
}
