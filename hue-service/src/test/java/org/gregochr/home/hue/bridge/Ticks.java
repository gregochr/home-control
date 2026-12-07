package org.gregochr.home.hue.bridge;

import java.time.Duration;

import org.gregochr.home.platform.core.testing.TestPatience;

/** Drives a {@link MonitorRig}'s scheduler: the probe and reconciliation start on their own threads. */
final class Ticks {

    private Ticks() {
    }

    /** Moves the scheduler on, and waits for the probe and reconciliation that the ticks started to finish. */
    static void advanceAndAwait(MonitorRig m, Duration by) throws InterruptedException {
        m.scheduler.advance(by);
        if (!m.monitor.awaitBackground(TestPatience.NETWORK)) {
            throw new AssertionError("The background reads did not finish");
        }
    }
}
