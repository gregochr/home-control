package org.gregochr.home.platform.core.command;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * What a lock-free reader may see of a queue: the running command and the queued ones, as one consistent pair that
 * is replaced as a whole at the end of every critical section, never changed in place.
 *
 * @param running the running command, or null
 * @param queued the queued commands, oldest first
 */
record QueueView(RunningCommand running, List<QueuedCommand> queued) {

    /** A queue with nothing in it. */
    static final QueueView EMPTY = new QueueView(null, List.of());

    /**
     * The terminal value of a queue whose lock shutdown gave up on: it reads as empty, and no holder can publish
     * over it (compared by identity, so it is never equal to a view that merely is empty).
     */
    static final QueueView ABANDONED = new QueueView(null, List.of());

    /** When the running command started, on the ticker, if one is running. */
    OptionalLong runningSince() {
        return running == null ? OptionalLong.empty() : OptionalLong.of(running.startedTick());
    }

    /** When the head was enqueued, on the ticker, if it is waiting with nothing running. */
    OptionalLong headWaitingSince() {
        if (running != null || queued.isEmpty()) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(queued.getFirst().enqueuedTick());
    }

    /**
     * Finds a command that is queued or running in this view. The view is published after the outcome of a command
     * that leaves the queue has been recorded, so a command that is not found is already final (look in the outcome
     * store next), and one that is found may have just finished.
     */
    Optional<CommandStatus> status(CommandId commandId) {
        if (running != null && running.command().id().equals(commandId)) {
            return Optional.of(running.status());
        }
        return find(commandId).map(QueuedCommand::queuedStatus);
    }

    /** Finds the acceptance sequence of a command that is queued or running in this view. */
    Optional<Long> sequenceOf(CommandId commandId) {
        if (running != null && running.command().id().equals(commandId)) {
            return Optional.of(running.command().sequence());
        }
        return find(commandId).map(QueuedCommand::sequence);
    }

    private Optional<QueuedCommand> find(CommandId commandId) {
        return queued.stream().filter(command -> command.id().equals(commandId)).findFirst();
    }
}
