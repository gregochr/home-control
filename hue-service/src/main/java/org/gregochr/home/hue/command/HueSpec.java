package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.Combination;

/**
 * The commands hue-service takes, as {@link CommandSpec}s (PLAN 3.3, 6.2). Every one is a desired-state command:
 * none ever goes stale, and nothing combines unless a spec says so. All hooks are pure.
 */
public sealed interface HueSpec extends CommandSpec
        permits OnSpec, OffSpec, ToggleSpec, LightSpec, RecallSpec, AllOffSpec {

    /**
     * Returns the fade the caller asked for.
     *
     * @return the transition in milliseconds, or null if the caller gave none
     */
    Integer transitionMs();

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
