package org.gregochr.home.platform.core.testing;

import java.time.Duration;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * Waits for a condition that another thread makes true, up to {@link TestPatience#NETWORK} (or a patience the test
 * names). A passing test waits only as long as the other thread takes; the limit only turns a hang into a failure.
 */
public final class Eventually {

    private static final Duration STEP = Duration.ofMillis(2);

    private Eventually() {
    }

    /**
     * Returns when the condition holds, or fails the test once {@link TestPatience#NETWORK} has passed.
     *
     * @param what what the test is waiting for, named in the failure
     * @param condition the condition another thread makes true
     */
    public static void await(String what, BooleanSupplier condition) {
        await(what, TestPatience.NETWORK, condition);
    }

    /**
     * Returns when the condition holds, or fails the test once the patience has passed.
     *
     * @param what what the test is waiting for, named in the failure
     * @param patience how long to wait before failing
     * @param condition the condition another thread makes true
     */
    public static void await(String what, Duration patience, BooleanSupplier condition) {
        long limit = System.nanoTime() + patience.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("Gave up waiting for " + what);
            }
            Pause.until(Deadline.after(Ticker.system(), STEP));
        }
    }
}
