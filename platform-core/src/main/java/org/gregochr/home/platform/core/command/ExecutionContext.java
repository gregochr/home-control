package org.gregochr.home.platform.core.command;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * What an executor knows about the command it runs. Everything is frozen when the command starts, so a toggle can't
 * read its own result.
 *
 * <p>Make one with {@link #of} (or the five-argument constructor), which derives {@code deadlineTick} from
 * {@code deadline}, so the two cannot disagree. The canonical constructor trusts what it is given (a record's
 * must be public); it does not check that the two deadlines match. Equality compares every component except the
 * ticker, which is a function and has no equality of its own: two contexts with the same state and deadlines are
 * equal whichever ticker reads them.
 *
 * @param before the command's family state just before it (reported, with any settling value applied), or null if
 *     unknown or the command has no family
 * @param target the command's target for its family, {@code desired(before)}, or null
 * @param resource the resource the command acts on
 * @param clock the platform's clock
 * @param deadline when the command's run time ({@code max-run}) is up, as a wall-clock instant, for display and for
 *     callers that need one. It moves with the wall clock: new code decides how long to wait from
 *     {@link #remaining()}, for timed lock and limiter waits, and fails the command when that passes; the platform
 *     never interrupts a running command for it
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
        this(before, target, resource, clock, deadline, Ticker.forClock(clock), tickOf(clock, deadline,
            Ticker.forClock(clock)));
    }

    /**
     * Creates a context on a given ticker, deriving the monotonic deadline from the wall-clock one: the ticker's
     * reading now plus what the clock says is left, saturating. Prefer this to the canonical constructor.
     *
     * @param before the family state just before the command
     * @param target the command's target
     * @param resource the resource the command acts on
     * @param clock the platform's clock
     * @param deadline when the command's run time is up
     * @param ticker the monotonic source the deadline is measured on
     * @return the context
     */
    public static ExecutionContext of(Object before, Object target, ResourceId resource, Clock clock,
            Instant deadline, LongSupplier ticker) {
        Objects.requireNonNull(ticker, "ticker");
        return new ExecutionContext(before, target, resource, clock, deadline, ticker,
            tickOf(clock, deadline, ticker));
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ExecutionContext that && deadlineTick == that.deadlineTick
            && Objects.equals(before, that.before) && Objects.equals(target, that.target)
            && resource.equals(that.resource) && clock.equals(that.clock) && deadline.equals(that.deadline);
    }

    @Override
    public int hashCode() {
        return Objects.hash(before, target, resource, clock, deadline, deadlineTick);
    }

    /** The deadline on the ticker: its reading now plus what the wall clock says is left, saturating. */
    private static long tickOf(Clock clock, Instant deadline, LongSupplier ticker) {
        Duration left = Duration.between(clock.instant(), Objects.requireNonNull(deadline, "deadline"));
        return ticker.getAsLong() + Ticker.nanos(left);
    }

    /**
     * Returns the command's run-time deadline on the monotonic ticker, so a step of the wall clock changes nothing.
     * Pass it down to every timed wait and exchange; a retry that reuses it gets only what is left. Use this, not
     * {@link #deadline()}, to decide how long to wait: {@code deadline} is a wall-clock instant, for display, and
     * moves with the clock.
     *
     * @return the deadline
     */
    public Deadline runDeadline() {
        return Deadline.at(ticker, deadlineTick);
    }

    /**
     * Returns how much of the run time is left, measured on the monotonic ticker: {@code runDeadline().remaining()}.
     * It is negative once the deadline has passed.
     *
     * @return the time left
     */
    public Duration remaining() {
        return runDeadline().remaining();
    }
}
