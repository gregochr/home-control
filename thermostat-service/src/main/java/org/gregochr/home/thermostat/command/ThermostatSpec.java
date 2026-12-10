package org.gregochr.home.thermostat.command;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.Combination;

/**
 * The commands thermostat-service takes, as {@link CommandSpec}s. Every one is a desired-state command: none ever
 * goes stale, and nothing combines. All hooks are pure.
 */
public sealed interface ThermostatSpec extends CommandSpec permits SetpointSpec, ModeSpec, BoostSpec {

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
