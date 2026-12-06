package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;

/** A manual scheduler that tells a test when something has been scheduled, so it need not poll. */
final class SignallingScheduler implements Scheduler {

    private final ManualScheduler delegate;
    private final Semaphore scheduled = new Semaphore(0);

    SignallingScheduler(ManualClock clock) {
        this.delegate = new ManualScheduler(clock);
    }

    @Override
    public ScheduledHandle schedule(Runnable task, Duration delay) {
        ScheduledHandle handle = delegate.schedule(task, delay);
        scheduled.release();
        return handle;
    }

    @Override
    public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
        ScheduledHandle handle = delegate.scheduleAtFixedRate(task, initialDelay, period);
        scheduled.release();
        return handle;
    }

    /** Waits, on the scheduler's own signal, until more than {@code count} tasks are pending. */
    void awaitPendingAbove(int count) throws InterruptedException {
        while (pendingTasks() <= count) {
            if (!scheduled.tryAcquire(BridgeKit.patience().toMillis(), TimeUnit.MILLISECONDS)) {
                throw new AssertionError("Fewer than " + (count + 1) + " tasks were scheduled within "
                    + BridgeKit.patience());
            }
        }
    }

    void advance(Duration amount) {
        delegate.advance(amount);
    }

    int pendingTasks() {
        return delegate.pendingTasks();
    }
}
