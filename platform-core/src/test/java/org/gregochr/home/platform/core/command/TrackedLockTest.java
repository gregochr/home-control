package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;
import static org.gregochr.home.platform.core.testing.TestPatience.SOCKET_SECONDS;

import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Condition;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.PolledTicker;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class TrackedLockTest {

    private final ManualTicker ticker = new ManualTicker(1_000L);
    private final TrackedLock lock = new TrackedLock(ticker);
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
    }

    @Test
    void aFreeLockHasNoHeldSince() {
        assertThat(lock.heldSince()).isEmpty();
    }

    @Test
    void aTakenLockSaysWhenItWasTakenUntilItIsReleased() {
        lock.lock();
        ticker.advance(Duration.ofNanos(500));

        assertThat(lock.heldSince()).hasValue(1_000L);
        lock.unlock();
        assertThat(lock.heldSince()).isEmpty();
    }

    @Test
    void aReentrantHoldKeepsTheOutermostTickAndIsHeldUntilTheOutermostUnlock() {
        lock.lock();
        ticker.advance(Duration.ofNanos(10));
        lock.lock();

        assertThat(lock.heldSince()).hasValue(1_000L);
        lock.unlock();
        assertThat(lock.heldSince()).hasValue(1_000L);
        lock.unlock();
        assertThat(lock.heldSince()).isEmpty();
    }

    @Test
    void tryLockTakesAFreeLockAndNotesIt() {
        assertThat(lock.tryLock()).isTrue();
        assertThat(lock.heldSince()).hasValue(1_000L);
        lock.unlock();
        assertThat(lock.heldSince()).isEmpty();
    }

    @Test
    void tryLockFailsOnALockAnotherThreadHoldsAndLeavesItsTickAlone() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch letGo = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> {
            lock.lock();
            held.countDown();
            awaitQuietly(letGo);
            lock.unlock();
        }, threads);
        assertThat(held.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        ticker.advance(Duration.ofNanos(5));

        assertThat(lock.tryLock()).isFalse();
        assertThat(lock.tryLock(TimeUnit.MILLISECONDS.toNanos(10))).isFalse();
        assertThat(lock.heldSince()).hasValue(1_000L);

        letGo.countDown();
        holder.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);
        assertThat(lock.tryLock(TimeUnit.MILLISECONDS.toNanos(10))).isTrue();
        assertThat(lock.heldSince()).hasValue(1_005L);
        lock.unlock();
    }

    @Test
    void aWaitOnAConditionIsNotHoldingTheLockAndTheHoldIsNotedAgainOnWaking() throws Exception {
        Condition ready = lock.newCondition();
        AtomicReference<Thread> waiter = new AtomicReference<>();
        AtomicReference<OptionalLong> afterWaking = new AtomicReference<>();
        CompletableFuture<Void> waiting = CompletableFuture.runAsync(() -> {
            waiter.set(Thread.currentThread());
            lock.lock();
            try {
                lock.await(ready);
                afterWaking.set(lock.heldSince());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                lock.unlock();
            }
        }, threads);
        await().atMost(PATIENCE).until(() -> waiter.get() != null && waiter.get().getState() == Thread.State.WAITING);
        assertThat(lock.heldSince()).isEmpty();
        ticker.advance(Duration.ofNanos(40));

        lock.lock();
        ready.signalAll();
        lock.unlock();
        waiting.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);

        assertThat(afterWaking.get()).hasValue(1_040L);
        assertThat(lock.heldSince()).isEmpty();
    }

    @Test
    void aTimedWaitReturnsWhatIsLeftAndNotesTheHoldAgain() throws Exception {
        Condition never = lock.newCondition();
        lock.lock();
        try {
            long left = lock.awaitNanos(never, TimeUnit.MILLISECONDS.toNanos(5));

            assertThat(left).isLessThanOrEqualTo(0);
            assertThat(lock.heldSince()).isPresent();
        } finally {
            lock.unlock();
        }
        assertThat(lock.heldSince()).isEmpty();
    }

    /** A thread that takes the lock and holds it until the test lets go. */
    private CountDownLatch holdTheLock() throws InterruptedException {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch letGo = new CountDownLatch(1);
        threads.submit(() -> {
            lock.lock();
            try {
                holding.countDown();
                awaitQuietly(letGo);
            } finally {
                lock.unlock();
            }
        });
        assertThat(holding.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        return letGo;
    }

    /** What a caller of {@code tryLockThroughInterrupts} on its own thread, with the interrupt flag set, saw. */
    private static final class Attempt {
        private final Thread thread;
        private volatile boolean taken;
        private volatile boolean flagKept;

        Attempt(TrackedLock lock, Deadline deadline) {
            thread = new Thread(() -> {
                Thread.currentThread().interrupt();
                taken = lock.tryLockThroughInterrupts(deadline);
                flagKept = Thread.currentThread().isInterrupted();
                if (taken) {
                    lock.unlock();
                }
            }, "test-try-lock");
            thread.setDaemon(true);
            thread.start();
        }

        boolean running() {
            return thread.isAlive();
        }

        void awaitEnd() throws InterruptedException {
            thread.join(PATIENCE.toMillis());
            assertThat(thread.isAlive()).as("the attempt ended").isFalse();
        }
    }

    @Test
    void aFreeLockIsTakenAtOnceByAnInterruptedThreadAndItsFlagIsKept() throws Exception {
        // The ticker never moves: a free lock must not need the deadline at all.
        PolledTicker clock = new PolledTicker();
        Attempt attempt = new Attempt(lock, Deadline.after(clock, Duration.ofSeconds(5)));

        attempt.awaitEnd();

        assertThat(attempt.taken).isTrue();
        assertThat(attempt.flagKept).isTrue();
    }

    @Test
    void aFreeLockIsTakenEvenWhenTheDeadlineHasAlreadyPassed() throws Exception {
        PolledTicker clock = new PolledTicker();
        Deadline passed = Deadline.after(clock, Duration.ZERO);

        Attempt attempt = new Attempt(lock, passed);
        attempt.awaitEnd();

        assertThat(attempt.taken).isTrue();
    }

    @Test
    void aBusyLockIsGivenUpAtOnceWhenTheDeadlineHasAlreadyPassed() throws Exception {
        CountDownLatch letGo = holdTheLock();
        PolledTicker clock = new PolledTicker();

        Attempt attempt = new Attempt(lock, Deadline.after(clock, Duration.ZERO));
        attempt.awaitEnd();
        letGo.countDown();

        assertThat(attempt.taken).isFalse();
        assertThat(attempt.flagKept).isTrue();
    }

    @Test
    void aBusyLockIsWaitedForThroughAnInterruptAndTheFlagIsPutBack() throws Exception {
        CountDownLatch letGo = holdTheLock();
        PolledTicker clock = new PolledTicker();
        Attempt attempt = new Attempt(lock, Deadline.after(clock, Duration.ofSeconds(10)));
        clock.awaitReads(6, () -> !attempt.running());

        letGo.countDown();
        attempt.awaitEnd();

        assertThat(attempt.taken).as("taken once the holder let go").isTrue();
        assertThat(attempt.flagKept).as("and the interrupt was put back").isTrue();
    }

    @Test
    void aBusyLockIsWaitedForUntilTheTickerReachesTheDeadlineAndNotOneNanosecondLonger() throws Exception {
        CountDownLatch letGo = holdTheLock();
        PolledTicker clock = new PolledTicker();
        Duration budget = Duration.ofMillis(50);
        Attempt attempt = new Attempt(lock, Deadline.after(clock, budget));
        clock.awaitReads(6, () -> !attempt.running());

        clock.advance(budget.minusNanos(1));
        clock.awaitReads(6, () -> !attempt.running());
        assertThat(attempt.running()).as("1 ns before the deadline it is still waiting").isTrue();

        clock.advance(Duration.ofNanos(1));
        attempt.awaitEnd();
        letGo.countDown();

        assertThat(attempt.taken).as("at the deadline it gives up").isFalse();
        assertThat(attempt.flagKept).isTrue();
    }

    @Test
    void aCallerThatWasNotInterruptedIsNotLeftInterruptedWhetherItTakesTheLockOrGivesUp() throws Exception {
        CountDownLatch letGo = holdTheLock();
        PolledTicker clock = new PolledTicker();
        Deadline budget = Deadline.after(clock, Duration.ofMillis(5));
        boolean[] flagLeft = new boolean[2];
        Thread caller = new Thread(() -> {
            boolean got = lock.tryLockThroughInterrupts(budget);
            flagLeft[0] = Thread.currentThread().isInterrupted() || got;
        });
        caller.setDaemon(true);
        caller.start();
        clock.awaitReads(6, () -> !caller.isAlive());
        clock.advance(Duration.ofMillis(5));
        caller.join(PATIENCE.toMillis());
        letGo.countDown();

        assertThat(caller.isAlive()).isFalse();
        assertThat(flagLeft[0]).as("gave up and left no interrupt behind").isFalse();

        Thread taker = new Thread(() -> {
            boolean got = lock.tryLockThroughInterrupts(Deadline.after(clock, Duration.ofSeconds(1)));
            flagLeft[1] = Thread.currentThread().isInterrupted() || !got;
            if (got) {
                lock.unlock();
            }
        });
        taker.setDaemon(true);
        taker.start();
        taker.join(PATIENCE.toMillis());

        assertThat(flagLeft[1]).as("took the lock and left no interrupt behind").isFalse();
    }

    @Test
    void aLockFreedExactlyAsTheBudgetRunsOutIsStillTakenByTheFinalTry() throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch letGo = new CountDownLatch(1);
        AtomicBoolean freed = new AtomicBoolean();
        threads.submit(() -> {
            lock.lock();
            holding.countDown();
            awaitQuietly(letGo);
            lock.unlock();
            freed.set(true);
        });
        assertThat(holding.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        PolledTicker base = new PolledTicker();
        Duration budget = Duration.ofMillis(50);
        AtomicBoolean armed = new AtomicBoolean();
        AtomicBoolean fired = new AtomicBoolean();
        // On the first read after it is armed, the ticker lets the holder go, waits until the lock really is free,
        // and only then reports the deadline as reached: the last look at the lock is the only one left to take it.
        LongSupplier hooked = () -> {
            if (armed.get() && fired.compareAndSet(false, true)) {
                letGo.countDown();
                await().atMost(PATIENCE).untilTrue(freed);
                base.advance(budget);
            }
            return base.getAsLong();
        };
        Attempt attempt = new Attempt(lock, Deadline.after(hooked, budget));
        base.awaitReads(6, () -> !attempt.running());
        assertThat(attempt.running()).isTrue();

        armed.set(true);
        attempt.awaitEnd();

        assertThat(fired).isTrue();
        assertThat(attempt.taken).as("taken by the last try after the deadline was reached").isTrue();
    }

    @Test
    void aLockThatFreesOneNanosecondBeforeTheDeadlineIsTaken() throws Exception {
        CountDownLatch letGo = holdTheLock();
        PolledTicker clock = new PolledTicker();
        Duration budget = Duration.ofMillis(50);
        Attempt attempt = new Attempt(lock, Deadline.after(clock, budget));
        clock.awaitReads(6, () -> !attempt.running());
        clock.advance(budget.minusNanos(1));
        clock.awaitReads(6, () -> !attempt.running());

        letGo.countDown();
        attempt.awaitEnd();

        assertThat(attempt.taken).isTrue();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(SOCKET_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
