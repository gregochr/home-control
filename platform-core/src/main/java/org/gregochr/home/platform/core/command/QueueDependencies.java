package org.gregochr.home.platform.core.command;

import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadFactory;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * Everything a service hands to {@link CommandQueues}.
 *
 * @param store the service's state store
 * @param clock the platform's wall clock, for the timestamps people read
 * @param scheduler runs settle timeouts and {@code await} deadlines
 * @param executor runs commands against the devices
 * @param projection reads command families out of reported state
 * @param availability fast-fails commands for devices known to be offline
 * @param liveness where each queue registers its computed checks
 * @param threads starts the workers (virtual threads in production)
 * @param ids makes new command IDs
 * @param ticker the monotonic source (nanoseconds) for every elapsed time and deadline: how long a command has
 *     waited or run, and what is stale
 */
public record QueueDependencies(StateStore store, Clock clock, Scheduler scheduler, CommandExecutor executor,
        FamilyProjection projection, AvailabilityCheck availability, LivenessRegistry liveness,
        ThreadFactory threads, Supplier<UUID> ids, LongSupplier ticker) {

    /**
     * Checks that nothing is null.
     *
     * @throws NullPointerException if any component is null
     */
    public QueueDependencies {
        Objects.requireNonNull(store, "store");
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(scheduler, "scheduler");
        Objects.requireNonNull(executor, "executor");
        Objects.requireNonNull(projection, "projection");
        Objects.requireNonNull(availability, "availability");
        Objects.requireNonNull(liveness, "liveness");
        Objects.requireNonNull(threads, "threads");
        Objects.requireNonNull(ids, "ids");
        Objects.requireNonNull(ticker, "ticker");
    }

    /**
     * Creates the dependencies with the ticker that goes with the clock: the system clock gets the real monotonic
     * source ({@link System#nanoTime()}), a test's manual clock is its own ticker (see {@link Ticker#forClock}).
     *
     * @param store the service's state store
     * @param clock the platform's clock
     * @param scheduler runs settle timeouts and {@code await} deadlines
     * @param executor runs commands against the devices
     * @param projection reads command families out of reported state
     * @param availability fast-fails commands for devices known to be offline
     * @param liveness where each queue registers its computed checks
     * @param threads starts the workers
     * @param ids makes new command IDs
     */
    public QueueDependencies(StateStore store, Clock clock, Scheduler scheduler, CommandExecutor executor,
            FamilyProjection projection, AvailabilityCheck availability, LivenessRegistry liveness,
            ThreadFactory threads, Supplier<UUID> ids) {
        this(store, clock, scheduler, executor, projection, availability, liveness, threads, ids,
            Ticker.forClock(clock));
    }
}
