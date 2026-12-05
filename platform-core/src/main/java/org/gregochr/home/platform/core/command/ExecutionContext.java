package org.gregochr.home.platform.core.command;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

import org.gregochr.home.platform.core.ResourceId;

/**
 * What an executor knows about the command it runs. Everything is frozen when the command starts, so a toggle can't
 * read its own result.
 *
 * @param before the command's family state just before it (reported, with any settling value applied), or null if
 *     unknown or the command has no family
 * @param target the command's target for its family, {@code desired(before)}, or null
 * @param resource the resource the command acts on
 * @param clock the platform's clock
 * @param deadline when the command's run time ({@code max-run}) is up. Executors use it for timed lock and limiter
 *     waits, and fail the command when it passes; the platform never interrupts a running command for it
 */
public record ExecutionContext(Object before, Object target, ResourceId resource, Clock clock, Instant deadline) {

    /**
     * Checks the required components.
     *
     * @throws NullPointerException if the resource, clock or deadline is null
     */
    public ExecutionContext {
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(deadline, "deadline");
    }
}
