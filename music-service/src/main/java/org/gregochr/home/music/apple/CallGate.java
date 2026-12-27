package org.gregochr.home.music.apple;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * Keeps within Apple's limit of about 20 calls a minute: one call at a time, and in any minute at most 10 searches and
 * 5 lookups for the list, 15 in all. The two have budgets of their own, so neither can starve the other.
 */
final class CallGate {

    static final Duration WINDOW = Duration.ofMinutes(1);

    /** What a call is for, with how many a minute it may have. */
    enum Use {
        SEARCH(10), LIST(5);

        private final int perMinute;

        Use(int perMinute) {
            this.perMinute = perMinute;
        }

        int perMinute() {
            return perMinute;
        }
    }

    private final LongSupplier ticker;
    private final Waiter waiter;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final Map<Use, Deque<Long>> starts = new EnumMap<>(Use.class);
    private boolean busy;
    private boolean closed;

    CallGate(LongSupplier ticker, Waiter waiter) {
        this.ticker = ticker;
        this.waiter = waiter;
        for (Use use : Use.values()) {
            starts.put(use, new ArrayDeque<>());
        }
    }

    /**
     * Waits for a turn: nobody else calling and the budget having room. It gives up at once when the budget will not
     * have room by the deadline. A turn that is given must be {@link #release() released}.
     *
     * @return false if the turn did not come by the deadline, or the gate is closed
     */
    boolean acquire(Use use, Deadline deadline) throws InterruptedException {
        lock.lockInterruptibly();
        try {
            while (!closed) {
                Duration free = freeInLocked(use);
                if (!busy && free.isZero()) {
                    busy = true;
                    starts.get(use).addLast(ticker.getAsLong());
                    return true;
                }
                Duration left = deadline.remaining();
                if (!left.isPositive() || free.compareTo(left) > 0) {
                    return false;
                }
                // With room in the budget a call is running, whose end is signalled; a full budget ends by itself.
                waiter.awaitUntil(changed, free.isZero() ? deadline : Deadline.after(ticker, free));
            }
            return false;
        } finally {
            lock.unlock();
        }
    }

    void release() {
        lock.lock();
        try {
            busy = false;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /** How long until the budget has room, zero if it has now. */
    Duration freeIn(Use use) {
        lock.lock();
        try {
            return freeInLocked(use);
        } finally {
            lock.unlock();
        }
    }

    /** Lets every waiter go, and gives no more turns. */
    void close() {
        lock.lock();
        try {
            closed = true;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    boolean closed() {
        lock.lock();
        try {
            return closed;
        } finally {
            lock.unlock();
        }
    }

    private Duration freeInLocked(Use use) {
        long now = ticker.getAsLong();
        long window = WINDOW.toNanos();
        Deque<Long> taken = starts.get(use);
        while (!taken.isEmpty() && now - taken.peekFirst() >= window) {
            taken.removeFirst();
        }
        return taken.size() < use.perMinute() ? Duration.ZERO
            : Duration.ofNanos(taken.peekFirst() + window - now);
    }
}
