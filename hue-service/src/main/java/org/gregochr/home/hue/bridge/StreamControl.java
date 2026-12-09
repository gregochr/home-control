package org.gregochr.home.hue.bridge;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * The state the event-stream loop shares with whoever stops it or forces it to reconnect, and with the liveness
 * check: whether it was stopped, whether a reconnect was forced, when it last made progress, and what to do to
 * the connection that is open.
 */
final class StreamControl {

    private final Clock clock;
    private final Waiter waiter;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition wake = lock.newCondition();
    private final AtomicBoolean forced = new AtomicBoolean();
    private volatile boolean stopped;
    private volatile Instant progress;
    private volatile Runnable abort = () -> { };
    private ScheduledHandle stale;

    StreamControl(Clock clock, Waiter waiter) {
        this.clock = clock;
        this.waiter = waiter;
        this.progress = clock.instant();
    }

    /** Records that the loop is alive now. */
    void touch() {
        progress = clock.instant();
    }

    /** How long since the loop last made progress. */
    Duration idle() {
        return Duration.between(progress, clock.instant());
    }

    boolean stopped() {
        return stopped;
    }

    /** Stops the loop: it ends the connection and its waits at once, and cancels the stale-stream timer. */
    void stop() {
        stopped = true;
        disarmStale();
        wakeAll();
        abort.run();
    }

    /** Forces the loop to end the connection and start the next at once, with no backoff. */
    void force() {
        forced.set(true);
        wakeAll();
        abort.run();
    }

    /** Returns whether a reconnect was forced, and clears the request. */
    boolean takeForced() {
        return forced.getAndSet(false);
    }

    /**
     * Arms the stale-stream timer unless one is already armed, so the first stream to end since the last catch-up
     * sets the deadline and later retries do not push it back.
     *
     * @param schedule starts the timer and gives its handle
     */
    synchronized void armStale(Supplier<ScheduledHandle> schedule) {
        if (!stopped && stale == null) {
            stale = schedule.get();
        }
    }

    /** Cancels the stale-stream timer, if armed: the stream has caught up, or the loop has stopped. */
    synchronized void disarmStale() {
        if (stale != null) {
            stale.cancel();
            stale = null;
        }
    }

    /**
     * Sets what ends the open connection: it must cancel the body subscription and wake the loop's wait for data.
     *
     * @param ends what to run on a stop or a forced reconnect
     */
    void attach(Runnable ends) {
        abort = ends;
    }

    /** Forgets the connection. */
    void detach() {
        abort = () -> { };
    }

    /**
     * Waits until {@code until}, a stop or a forced reconnect, whichever is first, recording progress at least
     * every {@code slice}.
     *
     * @param until when to stop waiting
     * @param slice the longest stretch to wait without recording progress
     * @throws InterruptedException if the thread is interrupted
     */
    void pause(Instant until, Duration slice) throws InterruptedException {
        lock.lock();
        try {
            while (!stopped && !forced.get() && clock.instant().isBefore(until)) {
                touch();
                Instant next = clock.instant().plus(slice);
                waiter.awaitUntil(wake, Deadline.untilWallClock(clock, next.isBefore(until) ? next : until));
            }
        } finally {
            lock.unlock();
        }
    }

    private void wakeAll() {
        lock.lock();
        try {
            wake.signalAll();
        } finally {
            lock.unlock();
        }
    }
}
