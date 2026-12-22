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
 * Brightness up and down: a step the bridge applies to each lit light (STEP-10, ADR-0036). It reads whether the
 * group is on when it starts, so it depends on its own family and supersedes nothing. Steps in the same direction
 * that queue up side by side merge into one bigger step with the later command's transition; an up and a down never
 * combine, because a light's minimum or maximum can clip either, so they are not exact inverses.
 *
 * <p>No level is predicted: the group's brightness is a mean, so a clipped light would make a prediction wrong.
 *
 * @param direction up or down
 * @param amount the step in percentage points, 1 to {@link #MAX_AMOUNT} (merging adds them)
 * @param transitionMs the fade in milliseconds, or null for the bridge's own
 */
public record BrightnessStepSpec(Direction direction, int amount, Integer transitionMs) implements HueSpec {

    /** The most a step carries, merged or not: the whole range. */
    public static final int MAX_AMOUNT = 100;

    /** How long a step may wait to start before it is dropped: the user has given up or will press again. */
    static final Duration RELATIVE_LIMIT = Duration.ofSeconds(5);

    /** Which way. */
    public enum Direction {
        /** Brighter. */
        UP("brightness-up"),
        /** Dimmer. */
        DOWN("brightness-down");

        private final String label;

        Direction(String label) {
            this.label = label;
        }

        /**
         * The command's name.
         *
         * @return the name
         */
        public String label() {
            return label;
        }
    }

    @Override
    public String name() {
        return direction.label();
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
    public Optional<Duration> staleAfter() {
        return Optional.of(RELATIVE_LIMIT);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Only up from off establishes its target: it sends {@code on}. A delta does nothing to an off group and says
     * nothing about a lit one, and down from off sends nothing.
     */
    @Override
    public boolean carriesOver(Object before) {
        return direction == Direction.DOWN || !Boolean.FALSE.equals(Lighting.from(before).on());
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return false;
    }

    @Override
    public Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
        if (earlierAdjacent instanceof BrightnessStepSpec earlier && earlier.direction == direction) {
            return Optional.of(new Combination.Merged(new BrightnessStepSpec(direction,
                Math.min(MAX_AMOUNT, earlier.amount + amount), transitionMs)));
        }
        return Optional.empty();
    }

    @Override
    public Optional<Duration> settleTimeout() {
        return HueSpec.settleAfter(transitionMs);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Off and up: on at the step. Off and down: unchanged, as nothing is sent. On, or unknown: on, with no
     * brightness (the bridge's report gives it) and the colour temperature as it was.
     */
    @Override
    public Object desired(Object before) {
        Lighting was = Lighting.from(before);
        if (Boolean.FALSE.equals(was.on())) {
            return direction == Direction.UP ? new Lighting(true, (double) amount, null, null) : before;
        }
        return new Lighting(true, null, was.mirek(), null);
    }
}
