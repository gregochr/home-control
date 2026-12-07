package org.gregochr.home.platform.core.testing;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.locks.Condition;

import org.gregochr.home.platform.core.time.Waiter;

/**
 * A {@link Waiter} for single-threaded tests: asked to wait, it moves the manual clock to the moment the caller
 * wanted and returns, so a caller that would wait never does.
 */
public final class AdvancingWaiter implements Waiter {

    private final ManualClock clock;

    public AdvancingWaiter(ManualClock clock) {
        this.clock = clock;
    }

    @Override
    public boolean awaitUntil(Condition condition, Instant until) {
        Duration left = Duration.between(clock.instant(), until);
        if (left.isPositive()) {
            clock.advance(left);
        }
        return false;
    }
}
