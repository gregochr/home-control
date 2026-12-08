package org.gregochr.home.platform.core.command;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * What an executor knows about the command it runs. Everything is frozen when the command starts, so a toggle can't
 * read its own result.
 *
 * @param before the command's family state just before it (reported, with any settling value applied), or null if
 *     unknown or the command has no family
 * @param target the command's target for its family, {@code desired(before)}, or null
 * @param resource the resource the command acts on
 * @param clock the platform's clock
 * @param deadline when the command's run time ({@code max-run}) is up, as a wall-clock instant for display and for
 *     callers that need one. Executors use it, or better {@link #remaining()}, for timed lock and limiter waits,
 *     and fail the command when it passes; the platform never interrupts a running command for it
 * @param ticker the monotonic source the deadline is measured on
 * @param deadlineTick the deadline on that source, in nanoseconds
 */
public record ExecutionContext(Object before, Object target, ResourceId resource, Clock clock, Instant deadline,
        LongSupplier ticker, long deadlineTick) {

    /**
     * Checks the required components.
     *
     * @throws NullPointerException if the resource, clock, deadline or ticker is null
     */
    public ExecutionContext {
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(deadline, "deadline");
        Objects.requireNonNull(ticker, "ticker");
    }

    /**
     * Creates a context whose monotonic deadline is the wall-clock deadline measured from now, on the ticker that
     * goes with the clock.
     *
     * @param before the family state just before the command
     * @param target the command's target
     * @param resource the resource the command acts on
     * @param clock the platform's clock
     * @param deadline when the command's run time is up
     */
    public ExecutionContext(Object before, Object target, ResourceId resource, Clock clock, Instant deadline) {
        this(before, target, resource, clock, deadline, Ticker.forClock(clock),
            tickOf(clock, deadline, Ticker.forClock(clock)));
    }

    /** The deadline on the ticker: its reading now plus what the wall clock says is left, saturating. */
    private static long tickOf(Clock clock, Instant deadline, LongSupplier ticker) {
        Duration left = Duration.between(clock.instant(), Objects.requireNonNull(deadline, "deadline"));
        return ticker.getAsLong() + Ticker.nanos(left);
    }

    /**
     * Returns how much of the run time is left, measured on the monotonic ticker, so a step of the wall clock
     * changes nothing. It is negative once the deadline has passed.
     *
     * @return the time left
     */
    public Duration remaining() {
        return Duration.ofNanos(deadlineTick - ticker.getAsLong());
    }
}
