package org.gregochr.home.platform.core.time;

import java.time.Duration;

/**
 * The seam for delayed and repeating work. Every class that waits takes a {@code java.time.Clock} for the time and
 * a {@code Scheduler} for the waiting, so tests can advance both by hand.
 */
public interface Scheduler {

    /**
     * Runs {@code task} once, after {@code delay}.
     *
     * @param task the work
     * @param delay how long to wait
     * @return a handle to cancel it
     */
    ScheduledHandle schedule(Runnable task, Duration delay);

    /**
     * Runs {@code task} repeatedly, at a fixed rate.
     *
     * @param task the work
     * @param initialDelay how long to wait before the first run
     * @param period the time between the starts of two runs
     * @return a handle to cancel it
     */
    ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period);
}
