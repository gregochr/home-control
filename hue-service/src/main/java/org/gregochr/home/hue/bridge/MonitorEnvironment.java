package org.gregochr.home.hue.bridge;

import java.time.Clock;
import java.util.Objects;
import java.util.random.RandomGenerator;

import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * What the monitor takes from its surroundings, so a test can supply manual time: the clock, how the loop waits,
 * the jitter source, the scheduler for the probe and reconciliation, and the registry for the loop's liveness
 * check.
 *
 * @param clock the clock
 * @param waiter how the event-stream loop waits for data and for a retry
 * @param random the jitter source for the reconnect backoff
 * @param scheduler runs the probe and reconciliation
 * @param liveness where the loop registers its liveness check
 */
public record MonitorEnvironment(Clock clock, Waiter waiter, RandomGenerator random, Scheduler scheduler,
        LivenessRegistry liveness) {

    /**
     * Checks that nothing is missing.
     *
     * @param clock the clock
     * @param waiter the waiter
     * @param random the jitter source
     * @param scheduler the scheduler
     * @param liveness the liveness registry
     */
    public MonitorEnvironment {
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(waiter, "waiter");
        Objects.requireNonNull(random, "random");
        Objects.requireNonNull(scheduler, "scheduler");
        Objects.requireNonNull(liveness, "liveness");
    }
}
