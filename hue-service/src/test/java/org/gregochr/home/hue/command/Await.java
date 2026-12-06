package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

import org.gregochr.home.hue.bridge.BridgeKit;

/**
 * Waits for a condition that another thread makes true and that nothing signals. It looks again every millisecond
 * of real time, as the bridge package's {@code ParkingWaiter} does, and gives up after the suite's patience.
 */
final class Await {

    private static final long POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(1);

    private Await() {
    }

    static void until(BooleanSupplier condition, String what) throws InterruptedException {
        Duration patience = BridgeKit.patience();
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
