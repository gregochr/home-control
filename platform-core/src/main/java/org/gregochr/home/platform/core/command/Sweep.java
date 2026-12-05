package org.gregochr.home.platform.core.command;

import java.util.Objects;
import java.util.Optional;

/**
 * What {@link CommandQueues#supersedeQueued} did to one resource's queue.
 *
 * @param superseded how many queued commands it removed
 * @param runningBefore the queue's running command, when it is of the swept family and was accepted before the
 *     superseding command: the caller waits for it to finish before it acts, because it may reach the device after
 *     the superseding command otherwise; empty if there is none
 */
public record Sweep(int superseded, Optional<CommandId> runningBefore) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if {@code runningBefore} is null
     * @throws IllegalArgumentException if {@code superseded} is negative
     */
    public Sweep {
        Objects.requireNonNull(runningBefore, "runningBefore");
        if (superseded < 0) {
            throw new IllegalArgumentException("superseded must not be negative: " + superseded);
        }
    }
}
