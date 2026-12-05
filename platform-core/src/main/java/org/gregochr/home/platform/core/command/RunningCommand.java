package org.gregochr.home.platform.core.command;

import java.time.Instant;
import java.util.Optional;

/**
 * The command a worker is executing, with the values frozen when it started.
 *
 * @param command the command
 * @param startedAt when it started
 * @param reported the whole reported state when the command started, to tell later reports from earlier ones
 * @param before the family's state preceding it (reported plus settling), or null
 * @param target {@code desired(before)} for the command's family, or null
 */
record RunningCommand(QueuedCommand command, Instant startedAt, Object reported, Object before, Object target) {

    /** Freezes the inputs of a command that is about to start; a command with no family has none. */
    static RunningCommand freeze(QueuedCommand head, Instant now, Object reported, DesiredTracker tracker) {
        Optional<CommandFamily> family = head.spec().family();
        if (family.isEmpty()) {
            return new RunningCommand(head, now, reported, null, null);
        }
        Object before = tracker.before(family.get(), reported);
        return new RunningCommand(head, now, reported, before, head.spec().desired(before));
    }

    Optional<CommandFamily> family() {
        return command.spec().family();
    }
}
