package org.gregochr.home.platform.client.follow;

import java.util.function.LongSupplier;
import java.util.random.RandomGenerator;

import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * What a stream loop is given instead of reaching for the system: the monotonic ticker, the scheduler for the
 * idle check, the waiter its backoff parks on, the jitter's source and the registry its liveness check joins. Every
 * age, deadline and backoff is measured on the ticker; the stream reads no wall clock.
 *
 * @param ticker the monotonic source that elapsed times and deadlines are measured on
 * @param scheduler runs the idle check
 * @param waiter the wait seam
 * @param random jitters the backoff
 * @param liveness the registry the loop's check is added to
 */
public record StreamEnvironment(LongSupplier ticker, Scheduler scheduler, Waiter waiter,
        RandomGenerator random, LivenessRegistry liveness) {
}
