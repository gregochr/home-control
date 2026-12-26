package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.Combination;

/**
 * Every command this service queues. All hooks are pure: whatever they need (a room's cap, the volume step) is fixed
 * when the command is accepted. The defaults describe a relative command with no family that nothing covers or
 * combines with; each spec overrides what it differs in (docs/STEP-4.md, "Command specs").
 */
public sealed interface SonosSpec extends CommandSpec
    permits TransportSpec, VolumeStepSpec, SetVolumeSpec, GroupVolumeSpec, GroupingSpec, PlaySpec,
        MuteSpec, RampSpec, ReloadSpec {

    /** How long a relative command may wait before it is dropped as stale, and for the locks it takes first. */
    Duration RELATIVE_LIMIT = Duration.ofSeconds(5);

    /**
     * How long a pause may wait, counted from when it was accepted, before it is dropped as stale, and for the locks
     * it takes before its first device call. Longer than {@link #RELATIVE_LIMIT}, so that a pause is not lost behind
     * a slow speaker; not for ever, so that a speaker back after minutes does not fall silent for an old press.
     */
    Duration PAUSE_LIMIT = Duration.ofSeconds(30);

    @Override
    default Optional<CommandFamily> family() {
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
    default Optional<Duration> staleAfter() {
        return Optional.empty();
    }

    @Override
    default boolean covers(CommandSpec earlier) {
        return false;
    }

    @Override
    default Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
        return Optional.empty();
    }

    @Override
    default Object desired(Object before) {
        return before;
    }
}
