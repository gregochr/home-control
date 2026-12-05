package org.gregochr.home.platform.core.time;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** The production {@link Scheduler}, a thin wrapper over a {@link ScheduledExecutorService}. */
public final class ExecutorScheduler implements Scheduler {

    private final ScheduledExecutorService executor;

    /**
     * Wraps an executor. The caller owns it and shuts it down.
     *
     * @param executor the executor that runs the tasks
     */
    public ExecutorScheduler(ScheduledExecutorService executor) {
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    @Override
    public ScheduledHandle schedule(Runnable task, Duration delay) {
        ScheduledFuture<?> future = executor.schedule(task, delay.toNanos(), TimeUnit.NANOSECONDS);
        return () -> future.cancel(false);
    }

    @Override
    public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
        ScheduledFuture<?> future = executor.scheduleAtFixedRate(task, initialDelay.toNanos(), period.toNanos(),
            TimeUnit.NANOSECONDS);
        return () -> future.cancel(false);
    }
}
