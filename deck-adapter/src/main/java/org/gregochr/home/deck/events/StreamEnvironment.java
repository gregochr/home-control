package org.gregochr.home.deck.events;

import java.time.Clock;
import java.util.function.LongSupplier;
import java.util.random.RandomGenerator;

import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * What a stream loop is given instead of reaching for the system: the wall clock, the monotonic ticker, the
 * scheduler for the idle check, the waiter its backoff parks on, the jitter's source and the registry its liveness
 * check joins. Every age, deadline and backoff is measured on the ticker; the clock is only for timestamps that
 * people read.
 *
 * @param clock the wall clock, for timestamps; nothing in the stream reads it now, and it is kept for step 5b's
 *     {@code *_sync_ts} Unix-seconds values
 * @param ticker the monotonic source that elapsed times and deadlines are measured on
 * @param scheduler runs the idle check
 * @param waiter the wait seam
 * @param random jitters the backoff
 * @param liveness the registry the loop's check is added to
 */
public record StreamEnvironment(Clock clock, LongSupplier ticker, Scheduler scheduler, Waiter waiter,
        RandomGenerator random, LivenessRegistry liveness) {
}
