package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Optional;
import java.util.function.Function;

import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.room.Catalogue;

/**
 * One command being run: what it is, the room it is for, and the deadlines it works to. Every deadline is on the
 * monotonic ticker the command's context carries, so a step of the wall clock changes none of them.
 *
 * @param command the command
 * @param context the frozen state, clock and command deadline
 * @param room the room, as the catalogue has it
 * @param lockDeadline when to stop waiting for the locks taken before the first device call
 * @param givesWay asked, for a pause, with the group about to be paused and nothing left to wait for: the outcome to
 *     end with instead of sending, or empty to send
 */
record Run(QueuedCommand command, ExecutionContext context, Catalogue.RoomEntry room, Deadline lockDeadline,
           Function<Group, Optional<Outcome.Executed>> givesWay) {

    /** The limit of one device call: it must also end before the command's own deadline. */
    static final Duration CALL_LIMIT = Duration.ofSeconds(5);
    /** The longest a relative command waits for locks before its first device call. */
    static final Duration RELATIVE_LOCK_WAIT = Duration.ofSeconds(5);

    /** A run that gives way to nothing. */
    Run(QueuedCommand command, ExecutionContext context, Catalogue.RoomEntry room, Deadline lockDeadline) {
        this(command, context, room, lockDeadline, group -> Optional.empty());
    }

    /**
     * Starts a run. A relative command (one that goes stale) waits at most {@link #RELATIVE_LOCK_WAIT} for the locks
     * it takes before its first device call, because a nudge that has waited that long behind someone else's
     * sequence is as stale as one that waited in its queue; any other command waits until its own deadline. A pause
     * is the exception: it may use what is left of {@link SonosSpec#PAUSE_LIMIT}, counted from when it was accepted.
     */
    static Run of(QueuedCommand command, ExecutionContext context, Catalogue.RoomEntry room) {
        return of(command, context, room, RELATIVE_LOCK_WAIT);
    }

    /** As {@link #of(QueuedCommand, ExecutionContext, Catalogue.RoomEntry)}, with the relative wait given. */
    static Run of(QueuedCommand command, ExecutionContext context, Catalogue.RoomEntry room,
                  Duration relativeLockWait) {
        Deadline limit = context.runDeadline();
        if (command.spec() instanceof TransportSpec transport && transport.action() == TransportSpec.Action.PAUSE) {
            limit = limit.earlier(Deadline.at(context.ticker(),
                command.enqueuedTick() + Ticker.nanos(SonosSpec.PAUSE_LIMIT)));
        } else if (command.spec().staleAfter().isPresent()) {
            limit = limit.atMost(relativeLockWait);
        }
        return new Run(command, context, room, limit);
    }

    /**
     * This run with another limit on the locks it takes before its first device call, and something to ask before a
     * pause is sent.
     */
    Run lockingBy(Deadline limit, Function<Group, Optional<Outcome.Executed>> instead) {
        return new Run(command, context, room, limit, instead);
    }

    /** How long ago the command was accepted, on the queue's ticker. */
    Duration waited() {
        return Duration.ofNanos(context.ticker().getAsLong() - command.enqueuedTick());
    }

    /** The deadline of the next device call. */
    Deadline callDeadline() {
        return context.runDeadline().atMost(CALL_LIMIT);
    }

    /** The deadline of a lock taken after a device call has been made. */
    Deadline commandDeadline() {
        return context.runDeadline();
    }
}
