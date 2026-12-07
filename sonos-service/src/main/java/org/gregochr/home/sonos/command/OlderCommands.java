package org.gregochr.home.sonos.command;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Waits for the older commands a sweep found already running. {@code supersedeQueued} removes what is still queued,
 * but a command a worker has already taken is left alone, and it may take a lock and reach a speaker after the
 * sweeping command's writes. So the sweeping command waits for each of them to finish first, as Hue's all-off does,
 * for no longer than a deadline: a command still running then is logged and the sweeping command goes on.
 */
final class OlderCommands {

    /** The longest a sweeping command waits for older commands that are already running, in total. */
    static final Duration RUNNING_WAIT = Duration.ofSeconds(10);

    private static final Logger LOG = LoggerFactory.getLogger(OlderCommands.class);

    /**
     * An older command that was running on a room's queue when the sweep reached it.
     *
     * @param room the room's resource
     * @param command the older command
     */
    record Older(ResourceId room, CommandId command) {
    }

    private OlderCommands() {
    }

    /**
     * How long to wait: {@link #RUNNING_WAIT}, and never past the command's own lock deadline.
     *
     * @param clock the clock
     * @param lockDeadline the command's deadline for the locks it takes
     * @return when to stop waiting
     */
    static Instant limit(Clock clock, Instant lockDeadline) {
        Instant limit = clock.instant().plus(RUNNING_WAIT);
        return limit.isBefore(lockDeadline) ? limit : lockDeadline;
    }

    /**
     * Waits for each command to be final, or for {@code waitUntil}.
     *
     * @param queues the platform's queues
     * @param older the commands to wait for
     * @param waitUntil when to stop waiting, in total
     * @param clock the clock the deadline is on
     * @throws InterruptedException if interrupted while waiting
     */
    static void await(CommandQueues queues, List<Older> older, Instant waitUntil, Clock clock)
        throws InterruptedException {
        for (Older each : older) {
            Duration left = Duration.between(clock.instant(), waitUntil);
            if (left.isPositive()) {
                awaitOne(queues, each, left);
            } else {
                stillRunning(each);
            }
        }
    }

    private static void awaitOne(CommandQueues queues, Older older, Duration left) throws InterruptedException {
        CompletableFuture<CommandStatus> done = queues.outcomes().await(older.command(), left);
        try {
            if (done.get().phase() != CommandStatus.Phase.FINAL) {
                stillRunning(older);
            }
        } catch (ExecutionException e) {
            LOG.debug("An older command on {} was no longer known", older.room().path());
        }
    }

    private static void stillRunning(Older older) {
        LOG.warn("An older volume command on {} was still running at the group-volume deadline",
            older.room().path());
    }
}
