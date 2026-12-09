package org.gregochr.home.platform.core.testing;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * A {@link Waiter} that blocks until the condition is signalled, however long that takes. It never polls and it
 * ignores the deadline it was given, so a caller that is not signalled stays parked: it shows up a missing
 * {@code signalAll}, which a polling waiter hides. A test must therefore wake callers by signal or interrupt.
 */
public final class BlockingWaiter implements Waiter {

    private final ReentrantLock monitor = new ReentrantLock();
    private final Condition arrived = monitor.newCondition();
    private int waits;

    @Override
    public boolean awaitUntil(Condition condition, Deadline deadline) throws InterruptedException {
        monitor.lock();
        try {
            waits++;
            arrived.signalAll();
        } finally {
            monitor.unlock();
        }
        condition.await();
        return true;
    }

    /**
     * Blocks until {@code count} waits have begun in all. A caller begins to wait while holding the limiter's
     * lock and gives it up only by waiting, so once this returns the caller is parked.
     *
     * @param count how many waits to wait for
     */
    public void awaitWaits(int count) throws InterruptedException {
        long nanos = TimeUnit.SECONDS.toNanos(TestPatience.SECONDS);
        monitor.lock();
        try {
            while (waits < count) {
                if (nanos <= 0) {
                    throw new AssertionError("Only " + waits + " waits began, wanted " + count);
                }
                nanos = arrived.awaitNanos(nanos);
            }
        } finally {
            monitor.unlock();
        }
    }
}
