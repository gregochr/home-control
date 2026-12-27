package org.gregochr.home.platform.core.command;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.stream.Stream;

/**
 * What a lock-free reader may see of a queue: the running command and the queued ones, as one consistent pair that
 * is replaced as a whole at the end of every critical section, never changed in place.
 *
 * @param running the running command, or null
 * @param queued the queued commands, oldest first
 * @param points the ramp's queued points, oldest first; they are internal and never found by a caller
 * @param ramp the installed ramp, or null
 * @param cancelled the queued ramp commands that were cancelled while they waited, with the outcome each must end as
 */
record QueueView(RunningCommand running, List<QueuedCommand> queued, List<QueuedCommand> points, RampView ramp,
        Map<CommandId, Outcome.Cancelled> cancelled) {

    /** A queue with nothing in it. */
    static final QueueView EMPTY = new QueueView(null, List.of(), List.of(), null);

    /**
     * The terminal value of a queue whose lock shutdown gave up on: it reads as empty, and no holder can publish
     * over it (compared by identity, so it is never equal to a view that merely is empty).
     */
    static final QueueView ABANDONED = new QueueView(null, List.of(), List.of(), null);

    /** A view with no cancelled ramp command. */
    QueueView(RunningCommand running, List<QueuedCommand> queued, List<QueuedCommand> points, RampView ramp) {
        this(running, queued, points, ramp, Map.of());
    }

    /** Whether a ramp is installed, or a ramp's command waits or runs, all as of this one view. */
    boolean rampAccepted() {
        return ramp != null || queued.stream().anyMatch(command -> command.spec() instanceof RampCommand)
            || running != null && running.command().spec() instanceof RampCommand;
    }

    /** When the running command started, on the ticker, if one is running. */
    OptionalLong runningSince() {
        return running == null ? OptionalLong.empty() : OptionalLong.of(running.startedTick());
    }

    /** When the head was enqueued, on the ticker, if it is waiting with nothing running. */
    OptionalLong headWaitingSince() {
        if (running != null) {
            return OptionalLong.empty();
        }
        return Stream.concat(queued.stream().limit(1), points.stream().limit(1))
            .mapToLong(QueuedCommand::enqueuedTick).reduce((first, second) -> first - second <= 0 ? first : second);
    }

    /**
     * Finds a command that is queued or running in this view. The view is published after the outcome of a command
     * that leaves the queue has been recorded, so a command that is not found is already final (look in the outcome
     * store next), and one that is found may have just finished (so look there even then). The one exception is an
     * abandoned queue, which reads as empty before its commands are recorded (see {@link PublishedView#dropped}).
     */
    Optional<CommandStatus> status(CommandId commandId) {
        if (running != null && !running.internal() && running.command().id().equals(commandId)) {
            return Optional.of(running.status());
        }
        if (ramp != null && ramp.id().equals(commandId)) {
            return Optional.of(ramp.status());
        }
        return find(commandId).map(QueuedCommand::queuedStatus);
    }

    /**
     * Whether this view holds the command and whoever claimed it is over with recording its outcome. Such an entry of
     * an abandoned queue's last view says nothing any more: the outcome history does, until it lets the outcome go.
     */
    boolean over(CommandId commandId) {
        return Stream.concat(queued.stream(),
                Stream.of(running == null ? null : running.command(), ramp == null ? null : ramp.command())
                    .filter(Objects::nonNull))
            .anyMatch(command -> command.id().equals(commandId) && command.settlement().isOver());
    }

    /** Finds the acceptance sequence of a command that is queued or running in this view. */
    Optional<Long> sequenceOf(CommandId commandId) {
        if (running != null && !running.internal() && running.command().id().equals(commandId)) {
            return Optional.of(running.command().sequence());
        }
        if (ramp != null && ramp.id().equals(commandId)) {
            return Optional.of(ramp.sequence());
        }
        return find(commandId).map(QueuedCommand::sequence);
    }

    private Optional<QueuedCommand> find(CommandId commandId) {
        return queued.stream().filter(command -> command.id().equals(commandId)).findFirst();
    }
}
