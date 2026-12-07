package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.time.Instant;

import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.sonos.room.Catalogue;

/**
 * One command being run: what it is, the room it is for, and the two deadlines it works to.
 *
 * @param command the command
 * @param context the frozen state, clock and command deadline
 * @param room the room, as the catalogue has it
 * @param lockDeadline when to stop waiting for the locks taken before the first device call
 */
record Run(QueuedCommand command, ExecutionContext context, Catalogue.RoomEntry room, Instant lockDeadline) {

    /** The limit of one device call: it must also end before the command's own deadline. */
    static final Duration CALL_LIMIT = Duration.ofSeconds(5);
    /** The longest a relative command waits for locks before its first device call. */
    static final Duration RELATIVE_LOCK_WAIT = Duration.ofSeconds(5);

    /**
     * Starts a run. A relative command (one that goes stale) waits at most {@link #RELATIVE_LOCK_WAIT} for the locks
     * it takes before its first device call, because a nudge that has waited that long behind someone else's
     * sequence is as stale as one that waited in its queue; any other command waits until its own deadline.
     */
    static Run of(QueuedCommand command, ExecutionContext context, Catalogue.RoomEntry room) {
        return of(command, context, room, RELATIVE_LOCK_WAIT);
    }

    /** As {@link #of(QueuedCommand, ExecutionContext, Catalogue.RoomEntry)}, with the relative wait given. */
    static Run of(QueuedCommand command, ExecutionContext context, Catalogue.RoomEntry room,
                  Duration relativeLockWait) {
        Instant limit = context.deadline();
        if (command.spec().staleAfter().isPresent()) {
            Instant relative = context.clock().instant().plus(relativeLockWait);
            limit = relative.isBefore(limit) ? relative : limit;
        }
        return new Run(command, context, room, limit);
    }

    /** The deadline of the next device call. */
    Instant callDeadline() {
        Instant limit = context.clock().instant().plus(CALL_LIMIT);
        return limit.isBefore(context.deadline()) ? limit : context.deadline();
    }

    /** The deadline of a lock taken after a device call has been made. */
    Instant commandDeadline() {
        return context.deadline();
    }
}
