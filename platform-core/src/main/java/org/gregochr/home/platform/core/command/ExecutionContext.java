package org.gregochr.home.platform.core.command;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.time.Deadline;

/**
 * What an executor knows about the command it runs. Everything is frozen when the command starts, so a toggle can't
 * read its own result.
 *
 * <p>Make one with {@link #of}, which derives {@code deadlineTick} from a run time on the ticker. The canonical
 * constructor trusts what it is given (a record's must be public). Equality compares every component except the
 * ticker, which is a function and has no equality of its own: two contexts with the same state and deadline tick
 * are equal whichever ticker reads them.
 *
 * @param before the command's family state just before it (reported, with any settling value applied), or null if
 *     unknown or the command has no family
 * @param target the command's target for its family, {@code desired(before)}, or null
 * @param resource the resource the command acts on
 * @param clock the platform's wall clock, for timestamps that people read; never for measuring time
 * @param ticker the monotonic source the deadline is measured on
 * @param deadlineTick when the command's run time ({@code max-run}) is up, on that source, in nanoseconds. Decide
 *     how long to wait from {@link #runDeadline()}, for timed lock and limiter waits, and fail the command when it
 *     passes; the platform never interrupts a running command for it
 * @param ledger what the command may ask of the queues (the applied ledger, settling and the sweep); like the
 *     ticker it is left out of equality, because it is a handle with no equality of its own
 */
public record ExecutionContext(Object before, Object target, ResourceId resource, Clock clock, LongSupplier ticker,
        long deadlineTick, CommandLedger ledger) {

    /**
     * Checks the required components.
     *
     * @throws NullPointerException if the resource, clock, ticker or ledger is null
     */
    public ExecutionContext {
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(ticker, "ticker");
        Objects.requireNonNull(ledger, "ledger");
    }

    /**
     * Creates a context with no queues behind it: its ledger throws if it is used. For an executor that never
     * touches the ledger, and for tests.
     *
     * @param before the family state just before the command
     * @param target the command's target
     * @param resource the resource the command acts on
     * @param clock the platform's wall clock
     * @param ticker the monotonic source the deadline is measured on
     * @param deadlineTick when the command's run time is up, on that source
     */
    public ExecutionContext(Object before, Object target, ResourceId resource, Clock clock, LongSupplier ticker,
            long deadlineTick) {
        this(before, target, resource, clock, ticker, deadlineTick, CommandLedger.unavailable());
    }

    /**
     * Creates a context whose deadline is a run time from now on a ticker; a run time too long to add (about 146
     * years) saturates.
     *
     * @param before the family state just before the command
     * @param target the command's target
     * @param resource the resource the command acts on
     * @param clock the platform's wall clock
     * @param ticker the monotonic source the deadline is measured on
     * @param runTime how long the command may run, from now on the ticker
     * @return the context
     * @throws NullPointerException if the ticker or the run time is null
     */
    public static ExecutionContext of(Object before, Object target, ResourceId resource, Clock clock,
            LongSupplier ticker, Duration runTime) {
        return new ExecutionContext(before, target, resource, clock, ticker, Deadline.after(ticker, runTime).tick());
    }

    /**
     * As {@link #of(Object, Object, ResourceId, Clock, LongSupplier, Duration)}, with the ledger the command is to
     * reach its queues through.
     *
     * @param before the family state just before the command
     * @param target the command's target
     * @param resource the resource the command acts on
     * @param clock the platform's wall clock
     * @param ticker the monotonic source the deadline is measured on
     * @param runTime how long the command may run, from now on the ticker
     * @param ledger what the command may ask of the queues
     * @return the context
     * @throws NullPointerException if the ticker, the run time or the ledger is null
     */
    public static ExecutionContext of(Object before, Object target, ResourceId resource, Clock clock,
            LongSupplier ticker, Duration runTime, CommandLedger ledger) {
        return new ExecutionContext(before, target, resource, clock, ticker, Deadline.after(ticker, runTime).tick(),
            ledger);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ExecutionContext that && deadlineTick == that.deadlineTick
            && Objects.equals(before, that.before) && Objects.equals(target, that.target)
            && resource.equals(that.resource) && clock.equals(that.clock);
    }

    @Override
    public int hashCode() {
        return Objects.hash(before, target, resource, clock, deadlineTick);
    }

    /**
     * Returns the command's run-time deadline on the monotonic ticker, so a step of the wall clock changes nothing.
     * Pass it down to every timed wait and exchange; a retry that reuses it gets only what is left.
     *
     * @return the deadline
     */
    public Deadline runDeadline() {
        return Deadline.at(ticker, deadlineTick);
    }
}
