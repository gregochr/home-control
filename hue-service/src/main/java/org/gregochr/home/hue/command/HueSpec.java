package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.Combination;

/**
 * The commands hue-service takes, as {@link CommandSpec}s (PLAN 3.3, 6.2). All but one are desired-state commands,
 * which never go stale; {@link BrightnessStepSpec} is relative, so it does (STEP-10). Nothing combines unless a spec
 * says so. All hooks are pure.
 */
public sealed interface HueSpec extends CommandSpec
        permits OnSpec, OffSpec, ToggleSpec, BrightnessStepSpec, LightSpec, RecallSpec, AllOffSpec, SnapshotSpec,
        RestoreSpec, RampSpec {

    /** What a transition adds to the time {@code desired} may wait for the bridge to report the result. */
    Duration SETTLE_MARGIN = Duration.ofSeconds(3);
    /** The longest a transition's result may wait in {@code desired}, however long the fade. */
    Duration SETTLE_CAP = Duration.ofSeconds(60);

    /**
     * The settle timeout of a command that carries a transition: the fade plus {@link #SETTLE_MARGIN}, at most
     * {@link #SETTLE_CAP}.
     *
     * @param transitionMs the fade in milliseconds, or null for none
     * @return the timeout, or empty (the queue's default) when there is no transition
     */
    static Optional<Duration> settleAfter(Integer transitionMs) {
        if (transitionMs == null) {
            return Optional.empty();
        }
        long millis = Math.min(transitionMs + SETTLE_MARGIN.toMillis(), SETTLE_CAP.toMillis());
        return Optional.of(Duration.ofMillis(millis));
    }

    @Override
    default Optional<Duration> staleAfter() {
        return Optional.empty();
    }

    @Override
    default Set<CommandFamily> dependsOn() {
        return Set.of();
    }

    @Override
    default boolean readsAtRunTime() {
        return false;
    }

    @Override
    default Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
        return Optional.empty();
    }
}
