package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import org.gregochr.home.platform.core.ResourceId;

/**
 * An accepted command, waiting in or running from a resource's queue.
 *
 * @param spec what the command is
 * @param id its identity
 * @param resource the resource it acts on
 * @param enqueuedAt when it was accepted (a merged command keeps the earlier time)
 * @param clientId the caller, from {@code X-Client-Id}
 * @param sequence the household-wide acceptance sequence, taken inside the accepting queue's lock in the same
 *     critical section that inserts the command; 0 until the command is accepted
 */
public record QueuedCommand(CommandSpec spec, CommandId id, ResourceId resource, Instant enqueuedAt,
        String clientId, long sequence) {

    /**
     * Checks that nothing is null.
     *
     * @throws NullPointerException if any component is null
     */
    public QueuedCommand {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(enqueuedAt, "enqueuedAt");
        Objects.requireNonNull(clientId, "clientId");
    }

    /**
     * Creates a command that has not been accepted yet, so it has no acceptance sequence.
     *
     * @param spec what the command is
     * @param id its identity
     * @param resource the resource it acts on
     * @param enqueuedAt when it was accepted
     * @param clientId the caller
     */
    public QueuedCommand(CommandSpec spec, CommandId id, ResourceId resource, Instant enqueuedAt, String clientId) {
        this(spec, id, resource, enqueuedAt, clientId, 0L);
    }

    /**
     * Returns this command with its acceptance sequence.
     *
     * @param accepted the sequence the accepting queue took
     * @return the numbered command
     */
    QueuedCommand accepted(long accepted) {
        return new QueuedCommand(spec, id, resource, enqueuedAt, clientId, accepted);
    }

    /**
     * Tells whether the command has waited too long to start: its {@code staleAfter}, counted from enqueue, has
     * passed (exactly the limit is still fresh).
     *
     * @param now the time it would start
     * @return true if it is stale
     */
    boolean staleAt(Instant now) {
        return spec.staleAfter().map(limit -> Duration.between(enqueuedAt, now).compareTo(limit) > 0).orElse(false);
    }

    /**
     * Describes the command as it waits.
     *
     * @return its status
     */
    CommandStatus queuedStatus() {
        return new CommandStatus(id, spec.name(), CommandStatus.Phase.QUEUED, null, clientId, enqueuedAt, null,
            null);
    }
}
