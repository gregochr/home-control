package org.gregochr.home.platform.core.command;

import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;

/**
 * A queue's lock that says, without being locked itself, when it was taken: the outermost acquisition notes the
 * monotonic tick in a volatile, and a wait on a {@link Condition} (which gives the lock up) clears it. A lock that
 * something holds for ever shows up as an old tick, which the liveness check reports, instead of freezing every
 * reader.
 */
final class TrackedLock {

    /** How long one wait for a busy lock lasts in real time before the deadline is read again. */
    private static final long SLICE_NANOS = 1_000_000L;

    private final ReentrantLock lock = new ReentrantLock();
    private final LongSupplier ticker;
    private volatile boolean held;
    private volatile long heldAtTick;

    TrackedLock(LongSupplier ticker) {
        this.ticker = ticker;
    }

    void lock() {
        lock.lock();
        markHeld();
    }

    boolean tryLock() {
        if (lock.tryLock()) {
            markHeld();
            return true;
        }
        return false;
    }

    boolean tryLock(long nanos) throws InterruptedException {
        if (lock.tryLock(nanos, TimeUnit.NANOSECONDS)) {
            markHeld();
            return true;
        }
        return false;
    }

    /**
     * Takes the lock before the deadline. A free lock is taken at once, even by an interrupted thread; a busy one is
     * waited for through any interrupt, which is put back when this ends. Used where the caller may already be
     * interrupted (shutdown) and still has to wait out a lock that is only briefly busy.
     *
     * <p>The wait goes round in slices of {@value #SLICE_NANOS} ns of real time and reads the deadline's ticker
     * between them, so what ends it is the deadline's own ticker, and a test that moves a manual ticker decides
     * exactly when. When the deadline has been reached, the wait ends with one last {@code tryLock()}, so a lock freed
     * just as the budget ran out is still taken, as a timed wait does.
     *
     * @param deadline the latest moment to give up
     * @return true if the lock is now held
     */
    boolean tryLockThroughInterrupts(Deadline deadline) {
        if (tryLock()) {
            return true;
        }
        boolean interrupted = false;
        try {
            long left = deadline.remainingNanos();
            while (left > 0) {
                try {
                    if (tryLock(Math.min(left, SLICE_NANOS))) {
                        return true;
                    }
                } catch (InterruptedException e) {
                    interrupted = true;
                }
                left = deadline.remainingNanos();
            }
            return tryLock();
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    void unlock() {
        if (lock.getHoldCount() == 1) {
            held = false;
        }
        lock.unlock();
    }

    Condition newCondition() {
        return lock.newCondition();
    }

    /** Waits on a condition of this lock, which the caller holds; the lock is not held while it waits. */
    void await(Condition condition) throws InterruptedException {
        held = false;
        try {
            condition.await();
        } finally {
            markHeld();
        }
    }

    /** Waits on a condition of this lock, which the caller holds, for at most {@code nanos}; returns what is left. */
    long awaitNanos(Condition condition, long nanos) throws InterruptedException {
        held = false;
        try {
            return condition.awaitNanos(nanos);
        } finally {
            markHeld();
        }
    }

    /** When the lock was taken, on the ticker, if something holds it right now. Never blocks. */
    OptionalLong heldSince() {
        return held ? OptionalLong.of(heldAtTick) : OptionalLong.empty();
    }

    /** The outermost acquisition notes when it happened. */
    private void markHeld() {
        if (lock.getHoldCount() == 1) {
            heldAtTick = ticker.getAsLong();
            held = true;
        }
    }
}
