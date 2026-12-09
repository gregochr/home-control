package org.gregochr.home.hue.bridge;

import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * A {@link Waiter} that passes every wait to another and counts them, so a test can tell that the code under test
 * went round its loop again, without asking whether a thread "is not done yet" (which races: a thread that returned
 * early may not have finished by the time the test looks).
 *
 * <p>The test calls {@link #finished()} when the thread under test ends, so that {@link #awaitCalls(int)} stops
 * waiting for waits that will never come: code that returned early then fails the test at once, and every time.
 */
final class CountingWaiter implements Waiter {

    private final Waiter delegate;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private int calls;
    private boolean finished;

    CountingWaiter(Waiter delegate) {
        this.delegate = delegate;
    }

    @Override
    public boolean awaitUntil(Condition condition, Deadline deadline) throws InterruptedException {
        lock.lock();
        try {
            calls++;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
        return delegate.awaitUntil(condition, deadline);
    }

    /** Says that the thread under test has ended, whatever the way. */
    void finished() {
        lock.lock();
        try {
            finished = true;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Waits until at least {@code count} waits have begun, or the thread under test has finished.
     *
     * @param count how many waits to wait for
     * @return how many had begun when the wait ended; fewer than {@code count} means it finished first
     * @throws InterruptedException if the test thread is interrupted
     */
    int awaitCalls(int count) throws InterruptedException {
        long nanos = TestPatience.NETWORK.toNanos();
        lock.lock();
        try {
            while (calls < count && !finished) {
                if (nanos <= 0) {
                    throw new AssertionError("Timed out waiting for " + count + " waits; " + calls + " began");
                }
                nanos = changed.awaitNanos(nanos);
            }
            return calls;
        } finally {
            lock.unlock();
        }
    }
}
