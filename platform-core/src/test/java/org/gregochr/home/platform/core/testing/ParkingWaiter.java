package org.gregochr.home.platform.core.testing;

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

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * A {@link Waiter} for tests that run on a manual clock. It parks the caller, records what the caller wanted to
 * wait for, and lets the caller go round again every millisecond of real time, so it notices both a signal and a
 * moved clock, and a signal that races with a wake-up can never be lost. A test waits until the callers it expects
 * are parked, reads what they are waiting for, and only then moves the clock, so nothing races.
 *
 * <p>A wait that begins again for the same deadline on the same thread is the same wait and is recorded once.
 * A caller counts as parked from its first wait until its thread ends.
 *
 * <p>"The same deadline" means the same tick: a wait is recorded again only when its tick differs from the thread's
 * last one, whichever ticker it is on.
 *
 * <p>Each wait is recorded twice over: as the {@link Deadline} itself ({@link #deadlines()}) and as the wall-clock
 * moment it stands for ({@link #untils()}), which the clock works out with {@link ManualClock#momentOf}. A deadline
 * on a ticker that has nothing to do with the clock (the system ticker, a standalone {@link ManualTicker}) has no
 * truthful moment, so the wait fails with an {@link AssertionError} instead of recording a meaningless one.
 *
 * <p>Because it polls, it cannot show a missing {@code signalAll}; {@link BlockingWaiter} does that.
 */
public final class ParkingWaiter implements Waiter {

    private static final long POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(1);
    private static final Duration PATIENCE = TestPatience.NETWORK;

    private final ManualClock clock;
    private final ReentrantLock monitor = new ReentrantLock();
    private final Condition changed = monitor.newCondition();
    private final List<Instant> untils = new ArrayList<>();
    private final List<Deadline> deadlines = new ArrayList<>();
    private final Map<Thread, Long> lastTick = new HashMap<>();
    private final Set<Thread> waiters = new HashSet<>();
    private final AtomicReference<RuntimeException> failNext = new AtomicReference<>();

    public ParkingWaiter(ManualClock clock) {
        this.clock = clock;
    }

    @Override
    public boolean awaitUntil(Condition condition, Deadline deadline) throws InterruptedException {
        RuntimeException failure = failNext.getAndSet(null);
        if (failure != null) {
            throw failure;
        }
        record(deadline);
        boolean signalled = condition.await(POLL_NANOS, TimeUnit.NANOSECONDS);
        return signalled || !deadline.hasPassed();
    }

    /** Makes the next wait, on whichever thread, throw the given exception instead of waiting. */
    public void failNextWait(RuntimeException failure) {
        failNext.set(failure);
    }

    private Instant momentOf(Deadline deadline) {
        return clock.momentOf(deadline).orElseThrow(() -> new AssertionError(
            "a wait on a ticker that has nothing to do with the clock has no moment to record: " + deadline));
    }

    private void record(Deadline deadline) {
        Instant until = momentOf(deadline);
        monitor.lock();
        try {
            Thread caller = Thread.currentThread();
            waiters.add(caller);
            Long previous = lastTick.put(caller, deadline.tick());
            if (previous == null || previous != deadline.tick()) {
                untils.add(until);
                deadlines.add(deadline);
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

    /** What each wait asked to wait until, as the deadline it was given, in the order the waits began. */
    public List<Deadline> deadlines() {
        monitor.lock();
        try {
            return List.copyOf(deadlines);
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
