package org.gregochr.home.platform.core.testing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.time.Waiter;

/**
 * A {@link Waiter} for tests that run on a manual clock. It parks the caller, records what the caller wanted to
 * wait for, and lets the caller go round again every millisecond of real time, so it notices both a signal and a
 * moved clock, and a signal that races with a wake-up can never be lost. A test waits until the callers it expects
 * are parked, reads what they are waiting for, and only then moves the clock, so nothing races.
 *
 * <p>A wait that begins again for the same moment on the same thread is the same wait and is recorded once.
 * A caller counts as parked from its first wait until its thread ends.
 *
 * <p>Because it polls, it cannot show a missing {@code signalAll}; {@link BlockingWaiter} does that.
 */
public final class ParkingWaiter implements Waiter {

    private static final long POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(1);
    private static final Duration PATIENCE = TestPatience.NETWORK;

    private final Clock clock;
    private final ReentrantLock monitor = new ReentrantLock();
    private final Condition changed = monitor.newCondition();
    private final List<Instant> untils = new ArrayList<>();
    private final Map<Thread, Instant> lastUntil = new HashMap<>();
    private final Set<Thread> waiters = new HashSet<>();
    private final AtomicReference<RuntimeException> failNext = new AtomicReference<>();

    public ParkingWaiter(Clock clock) {
        this.clock = clock;
    }

    @Override
    public boolean awaitUntil(Condition condition, Instant until) throws InterruptedException {
        RuntimeException failure = failNext.getAndSet(null);
        if (failure != null) {
            throw failure;
        }
        record(until);
        boolean signalled = condition.await(POLL_NANOS, TimeUnit.NANOSECONDS);
        return signalled || clock.instant().isBefore(until);
    }

    /** Makes the next wait, on whichever thread, throw the given exception instead of waiting. */
    public void failNextWait(RuntimeException failure) {
        failNext.set(failure);
    }

    private void record(Instant until) {
        monitor.lock();
        try {
            Thread caller = Thread.currentThread();
            waiters.add(caller);
            if (!until.equals(lastUntil.put(caller, until))) {
                untils.add(until);
            }
            changed.signalAll();
        } finally {
            monitor.unlock();
        }
    }

    /** How many distinct waits have begun. */
    public int entries() {
        monitor.lock();
        try {
            return untils.size();
        } finally {
            monitor.unlock();
        }
    }

    /** What each wait asked to wait until, in the order the waits began. */
    public List<Instant> untils() {
        monitor.lock();
        try {
            return List.copyOf(untils);
        } finally {
            monitor.unlock();
        }
    }

    /** Blocks until at least {@code count} distinct waits have begun in all. */
    public void awaitEntries(int count) throws InterruptedException {
        await(() -> untils.size() >= count, "waits to begin: " + count);
    }

    /** Blocks until some caller has begun to wait until exactly {@code moment}. */
    public void awaitUntilRecorded(Instant moment) throws InterruptedException {
        await(() -> untils.contains(moment), "a wait until " + moment);
    }

    /** Blocks until exactly {@code count} callers are parked: have waited and have not yet finished. */
    public void awaitParked(int count) throws InterruptedException {
        await(() -> waiters.stream().filter(Thread::isAlive).count() == count, "parked callers: " + count);
    }

    private void await(BooleanSupplier ready, String what) throws InterruptedException {
        long end = System.nanoTime() + PATIENCE.toNanos();
        monitor.lock();
        try {
            while (!ready.getAsBoolean()) {
                if (System.nanoTime() - end > 0) {
                    throw new AssertionError("Timed out waiting for " + what);
                }
                changed.await(POLL_NANOS, TimeUnit.NANOSECONDS);
            }
        } finally {
            monitor.unlock();
        }
    }
}
