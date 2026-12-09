package org.gregochr.home.hue.bridge;

import java.util.Objects;
import java.util.function.LongSupplier;
import java.util.random.RandomGenerator;

import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * What the monitor takes from its surroundings, so a test can supply manual time: the monotonic ticker, how the loop
 * waits, the jitter source, the scheduler for the probe and reconciliation, and the registry for the loop's liveness
 * check.
 *
 * @param ticker the monotonic ticker every wait and every elapsed time is measured on
 * @param waiter how the event-stream loop waits for data and for a retry
 * @param random the jitter source for the reconnect backoff
 * @param scheduler runs the probe and reconciliation
 * @param liveness where the loop registers its liveness check
 */
public record MonitorEnvironment(LongSupplier ticker, Waiter waiter, RandomGenerator random, Scheduler scheduler,
        LivenessRegistry liveness) {

    /**
     * Checks that nothing is missing.
     *
     * @param ticker the monotonic ticker
     * @param waiter the waiter
     * @param random the jitter source
     * @param scheduler the scheduler
     * @param liveness the liveness registry
     */
    public MonitorEnvironment {
        Objects.requireNonNull(ticker, "ticker");
        Objects.requireNonNull(waiter, "waiter");
        Objects.requireNonNull(random, "random");
        Objects.requireNonNull(scheduler, "scheduler");
        Objects.requireNonNull(liveness, "liveness");
    }
}
