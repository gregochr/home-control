package org.gregochr.home.platform.core.time;

import java.util.concurrent.locks.Condition;

/**
 * The wait seam. Everything in the device client that waits for a time or a signal does it through a
 * {@code Waiter}, so tests can park the waiting threads and move a manual clock instead of really waiting.
 */
@FunctionalInterface
public interface Waiter {

    /**
     * Waits on {@code condition} until it is signalled or {@code deadline} passes. The caller holds the condition's
     * lock, as for {@link Condition#await()}, and must re-check its own state afterwards: a wake-up can be
     * spurious, so a wait may return before the deadline, and a caller checks {@link Deadline#hasPassed()} before
     * it gives up.
     *
     * @param condition the condition to wait on
     * @param deadline the latest moment to wake
     * @return false if the time ran out, true if the wait ended before that
     * @throws InterruptedException if the thread is interrupted
     */
    boolean awaitUntil(Condition condition, Deadline deadline) throws InterruptedException;
}
