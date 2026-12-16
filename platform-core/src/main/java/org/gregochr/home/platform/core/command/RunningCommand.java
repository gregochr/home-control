package org.gregochr.home.platform.core.command;

import java.time.Instant;
import java.util.Optional;

import org.gregochr.home.platform.core.time.Ticker;

/**
 * The command a worker is executing, with the values frozen when it started.
 *
 * @param command the command
 * @param startedAt when it started, as a wall-clock timestamp for people
 * @param startedTick when it started, on the monotonic ticker; how long it has run, and its deadline, are measured
 *     from this
 * @param reported the whole reported state when the command started, to tell later reports from earlier ones
 * @param before the family's state preceding it (reported plus settling), or null
 * @param target {@code desired(before)} for the command's family, or null
 */
record RunningCommand(QueuedCommand command, Instant startedAt, long startedTick, Object reported, Object before,
        Object target) {

    /** Freezes the inputs of a command that is about to start; a command with no family has none. */
    static RunningCommand freeze(QueuedCommand head, Instant now, long tick, Object reported,
            DesiredTracker tracker) {
        Optional<CommandFamily> family = head.spec().family();
        if (family.isEmpty()) {
            return new RunningCommand(head, now, tick, reported, null, null);
        }
        Object before = tracker.before(family.get(), reported);
        return new RunningCommand(head, now, tick, reported, before, head.spec().desired(before));
    }

    /** Runs the command through the service's executor, with the inputs frozen when it started. */
    Outcome.Executed execute(QueueDependencies deps, QueueConfig config, CommandLedger ledger) {
        ExecutionContext context = new ExecutionContext(before, target, command.resource(), deps.clock(),
            deps.ticker(), startedTick + Ticker.nanos(config.maxRun()), ledger);
        return GuardedExecution.run(deps.executor(), command, context);
    }

    /** Describes the command as it runs. */
    CommandStatus status() {
        return new CommandStatus(command.id(), command.spec().name(), CommandStatus.Phase.RUNNING, null,
            command.clientId(), command.enqueuedAt(), startedAt, null);
    }

    /** True for a ramp's point, which is no one's command: it has no status, no pending id and no outcome. */
    boolean internal() {
        return command.spec() instanceof RampPoint;
    }

    Optional<CommandFamily> family() {
        return command.spec().family();
    }
}
