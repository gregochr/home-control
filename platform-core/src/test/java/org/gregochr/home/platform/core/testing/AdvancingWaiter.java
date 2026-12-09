package org.gregochr.home.platform.core.testing;

import java.time.Duration;
import java.util.concurrent.locks.Condition;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * A {@link Waiter} for single-threaded tests: asked to wait, it moves the manual clock by what is left of the
 * deadline and returns, so a caller that would wait never does. It can drive only a deadline on a ticker that the
 * clock moves (the clock's own ticker, one that follows it, or one coupled to it); for any other it throws, rather
 * than leave the caller to spin on a deadline that never comes.
 */
public final class AdvancingWaiter implements Waiter {

    private final ManualClock clock;

    public AdvancingWaiter(ManualClock clock) {
        this.clock = clock;
    }

    @Override
    public boolean awaitUntil(Condition condition, Deadline deadline) {
        Duration left = deadline.remaining();
        if (left.isPositive()) {
            clock.advance(left);
            if (!deadline.hasPassed()) {
                throw new AssertionError("waiter cannot drive this deadline's ticker");
            }
        }
        return false;
    }
}
