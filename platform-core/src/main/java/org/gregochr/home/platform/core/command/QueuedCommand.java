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
 */
public record QueuedCommand(CommandSpec spec, CommandId id, ResourceId resource, Instant enqueuedAt,
        String clientId) {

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
     * Describes the command as it waits or runs.
     *
     * @param isRunning true if it is running, false if it is queued
     * @return its status
     */
    CommandStatus status(boolean isRunning) {
        return new CommandStatus(id, spec.name(), isRunning ? CommandStatus.Phase.RUNNING : CommandStatus.Phase.QUEUED,
            null);
    }
}
