package org.gregochr.home.hue.bridge;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

/**
 * Waits for a condition that another thread makes true and that nothing signals. It looks again every millisecond
 * of real time, as the bridge package's {@code ParkingWaiter} does, and gives up after the suite's patience.
 */
public final class Await {

    private static final long POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(1);

    private Await() {
    }

    /**
     * Waits until the condition holds.
     *
     * @param condition what to wait for
     * @param what what it is, for the failure message
     * @throws InterruptedException if interrupted
     */
    public static void until(BooleanSupplier condition, String what) throws InterruptedException {
        Duration patience = TestPatience.PATIENCE;
        long end = System.nanoTime() + patience.toNanos();
        ReentrantLock lock = new ReentrantLock();
        Condition never = lock.newCondition();
        lock.lock();
        try {
            while (!condition.getAsBoolean()) {
                if (System.nanoTime() - end > 0) {
                    throw new AssertionError("Timed out waiting for " + what);
                }
                never.await(POLL_NANOS, TimeUnit.NANOSECONDS);
            }
        } finally {
            lock.unlock();
        }
    }
}
