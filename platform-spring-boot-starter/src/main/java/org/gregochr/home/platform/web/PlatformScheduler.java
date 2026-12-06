package org.gregochr.home.platform.web;

import java.time.Duration;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import org.gregochr.home.platform.core.time.ExecutorScheduler;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;

/**
 * The production {@link Scheduler}: two daemon threads, closed with the application context. Cancelled tasks are
 * removed from the queue at once, because every finished {@code Prefer: wait} cancels its deadline.
 */
public final class PlatformScheduler implements Scheduler, AutoCloseable {

    private static final int THREADS = 2;

    private final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(THREADS,
        Thread.ofPlatform().daemon().name("home-scheduler-", 0).factory());
    private final ExecutorScheduler delegate = new ExecutorScheduler(executor);

    /** Creates the scheduler. */
    public PlatformScheduler() {
        executor.setRemoveOnCancelPolicy(true);
    }

    @Override
    public ScheduledHandle schedule(Runnable task, Duration delay) {
        return delegate.schedule(task, delay);
    }

    @Override
    public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
        return delegate.scheduleAtFixedRate(task, initialDelay, period);
    }

    /** Stops the threads, dropping what is still scheduled. */
    @Override
    public void close() {
        executor.shutdownNow();
    }
}
