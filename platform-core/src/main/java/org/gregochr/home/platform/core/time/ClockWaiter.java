package org.gregochr.home.platform.core.time;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;

/**
 * The production {@link Waiter}: it waits for real, for as long as the deadline's own ticker says is left. It holds
 * no clock, so a step of the wall clock cannot lengthen or cut a wait.
 */
public final class ClockWaiter implements Waiter {

    @Override
    public boolean awaitUntil(Condition condition, Deadline deadline) throws InterruptedException {
        long left = deadline.remainingNanos();
        if (left <= 0) {
            return false;
        }
        return condition.await(left, TimeUnit.NANOSECONDS);
    }
}
