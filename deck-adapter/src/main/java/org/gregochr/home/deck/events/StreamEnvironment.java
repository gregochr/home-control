package org.gregochr.home.deck.events;

import java.time.Clock;
import java.util.random.RandomGenerator;

import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * What a stream loop is given instead of reaching for the system: the clock, the scheduler for the idle check, the
 * waiter its backoff parks on, the jitter's source and the registry its liveness check joins.
 *
 * @param clock the time source
 * @param scheduler runs the idle check
 * @param waiter the wait seam
 * @param random jitters the backoff
 * @param liveness the registry the loop's check is added to
 */
public record StreamEnvironment(Clock clock, Scheduler scheduler, Waiter waiter, RandomGenerator random,
        LivenessRegistry liveness) {
}
