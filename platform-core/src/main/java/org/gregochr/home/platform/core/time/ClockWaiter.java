package org.gregochr.home.platform.core.time;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;

/** The production {@link Waiter}: it waits for real, for as long as its clock says is left. */
public final class ClockWaiter implements Waiter {

    private final Clock clock;

    /**
     * Creates a waiter.
     *
     * @param clock the clock that says how much time is left
     */
    public ClockWaiter(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public boolean awaitUntil(Condition condition, Instant until) throws InterruptedException {
        Duration left = Duration.between(clock.instant(), until);
        if (left.isZero() || left.isNegative()) {
            return false;
        }
        return condition.await(left.toNanos(), TimeUnit.NANOSECONDS);
    }
}
