package org.gregochr.home.platform.client.follow;

import java.time.Duration;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Where a {@link StreamLoop}'s thread waits, out a back-off or a pause, and is woken from. */
final class Parking {

    private static final Logger LOG = LoggerFactory.getLogger(StreamLoop.class);

    private final String service;
    private final StreamSettings settings;
    private final StreamEnvironment environment;
    private final BooleanSupplier stopped;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition wake = lock.newCondition();

    Parking(String service, StreamSettings settings, StreamEnvironment environment, BooleanSupplier stopped) {
        this.service = service;
        this.settings = settings;
        this.environment = environment;
        this.stopped = stopped;
    }

    /**
     * Waits for the delay, or until it is over for another reason or the loop stops, recording progress before each
     * slice. A waiter that fails is logged and the wait ends early, so the loop is never lost to it.
     */
    void waitOut(Duration delay, BooleanSupplier over, Runnable progress) throws InterruptedException {
        Deadline until = Deadline.after(environment.ticker(), delay);
        lock.lock();
        try {
            while (!stopped.getAsBoolean() && !over.getAsBoolean() && !until.hasPassed()) {
                progress.run();
                environment.waiter().awaitUntil(wake, until.atMost(settings.progressSlice()));
            }
        } catch (RuntimeException e) {
            LOG.warn("The {} stream loop's wait failed with {}; it goes on", service, e.getClass().getSimpleName());
        } finally {
            lock.unlock();
        }
    }

    /** Wakes the thread, so it looks again at whether its wait is over. */
    void signal() {
        lock.lock();
        try {
            wake.signalAll();
        } finally {
            lock.unlock();
        }
    }
}
