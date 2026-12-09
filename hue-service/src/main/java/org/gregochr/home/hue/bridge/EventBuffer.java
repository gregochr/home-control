package org.gregochr.home.hue.bridge;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * The bounded hand-over between the HTTP client's thread, which parses the stream, and the {@code hue-events}
 * thread, which applies it. During a resync nothing drains it, so it is also the buffer of events that arrive
 * while the full read is in flight. A batch that does not fit makes the buffer overflow for good: the connection
 * is restarted, so nothing is kept after that.
 */
final class EventBuffer {

    /**
     * What a drain found.
     *
     * @param events the events taken, in arrival order
     * @param overflowed whether the buffer overflowed
     * @param ended whether the stream has ended
     * @param cause why it ended, or null if it ended cleanly or has not ended
     */
    record Drained(List<CacheEvent> events, boolean overflowed, boolean ended, Throwable cause) {
    }

    private final int capacity;
    private final Waiter waiter;
    private final Clock clock;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final List<CacheEvent> events = new ArrayList<>();
    private boolean overflowed;
    private boolean ended;
    private boolean woken;
    private Throwable cause;

    EventBuffer(int capacity, Waiter waiter, Clock clock) {
        this.capacity = capacity;
        this.waiter = waiter;
        this.clock = clock;
    }

    /** Adds a batch, or overflows if the whole batch does not fit. Returns whether it was added. */
    boolean offer(List<CacheEvent> batch) {
        lock.lock();
        try {
            if (overflowed || events.size() + batch.size() > capacity) {
                overflowed = true;
                events.clear();
                changed.signalAll();
                return false;
            }
            events.addAll(batch);
            changed.signalAll();
            return true;
        } finally {
            lock.unlock();
        }
    }

    boolean overflowed() {
        lock.lock();
        try {
            return overflowed;
        } finally {
            lock.unlock();
        }
    }

    /** The stream ended: cleanly if {@code failure} is null. */
    void end(Throwable failure) {
        lock.lock();
        try {
            if (!ended) {
                ended = true;
                cause = failure;
            }
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /** Makes the consumer's current or next wait return at once. */
    void wake() {
        lock.lock();
        try {
            woken = true;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Waits until there is something to take, the buffer overflowed, the stream ended, the consumer was woken, or
     * {@code until} passes, all through the {@link Waiter}.
     */
    void awaitChange(Instant until) throws InterruptedException {
        lock.lock();
        try {
            while (events.isEmpty() && !overflowed && !ended && !woken && clock.instant().isBefore(until)) {
                waiter.awaitUntil(changed, Deadline.untilWallClock(clock, until));
            }
        } finally {
            lock.unlock();
        }
    }

    /** Takes everything buffered, and clears the wake-up. The overflow and end are not cleared. */
    Drained drain() {
        lock.lock();
        try {
            List<CacheEvent> taken = List.copyOf(events);
            events.clear();
            woken = false;
            return new Drained(taken, overflowed, ended, cause);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Waits, in real time, until at least {@code count} events are buffered. For tests that must know an event
     * has arrived before they go on.
     *
     * @return whether the events arrived within the patience
     */
    boolean awaitSize(int count, Duration patience) throws InterruptedException {
        long nanos = patience.toNanos();
        lock.lock();
        try {
            while (events.size() < count) {
                if (nanos <= 0) {
                    return false;
                }
                nanos = changed.awaitNanos(nanos);
            }
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Waits, in real time, until the stream has ended. For tests that must know the end has reached the buffer
     * before they go on.
     *
     * @return whether the stream ended within the patience
     */
    boolean awaitEnded(Duration patience) throws InterruptedException {
        long nanos = patience.toNanos();
        lock.lock();
        try {
            while (!ended) {
                if (nanos <= 0) {
                    return false;
                }
                nanos = changed.awaitNanos(nanos);
            }
            return true;
        } finally {
            lock.unlock();
        }
    }
}
