package org.gregochr.home.sonos.testing;

import java.time.Duration;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.testing.Pause;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * Waits for a condition that another thread makes true, up to {@link TestPatience#NETWORK}. A passing test waits only
 * as long as the other thread takes; the limit only turns a hang into a failure.
 */
public final class Eventually {

    private static final Duration STEP = Duration.ofMillis(2);

    private Eventually() {
    }

    /** Returns when the condition holds, or fails the test. */
    public static void await(String what, BooleanSupplier condition) {
        long limit = System.nanoTime() + TestPatience.NETWORK.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("Gave up waiting for " + what);
            }
            Pause.until(Deadline.after(Ticker.system(), STEP));
        }
    }
}
