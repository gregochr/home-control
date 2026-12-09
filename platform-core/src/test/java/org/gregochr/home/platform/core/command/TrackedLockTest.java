package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Condition;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class TrackedLockTest {

    private static final Duration PATIENCE = Duration.ofSeconds(20);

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

    @Test
    void aFreeLockIsTakenAtOnceByAnInterruptedThreadAndItsFlagIsKept() throws Exception {
        boolean[] result = new boolean[2];
        Thread caller = new Thread(() -> {
            Thread.currentThread().interrupt();
            result[0] = lock.tryLockThroughInterrupts(TimeUnit.SECONDS.toNanos(5));
            result[1] = Thread.currentThread().isInterrupted();
            lock.unlock();
        });
        caller.start();
        caller.join(PATIENCE.toMillis());

        assertThat(result).containsExactly(true, true);
    }

    @Test
    void aBusyLockIsWaitedForThroughAnInterruptAndTheFlagIsPutBack() throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch letGo = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> {
            lock.lock();
            try {
                holding.countDown();
                awaitQuietly(letGo);
            } finally {
                lock.unlock();
            }
        }, threads);
        assertThat(holding.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        boolean[] result = new boolean[2];
        Thread caller = new Thread(() -> {
            Thread.currentThread().interrupt();
            result[0] = lock.tryLockThroughInterrupts(TimeUnit.SECONDS.toNanos(10));
            result[1] = Thread.currentThread().isInterrupted();
            if (result[0]) {
                lock.unlock();
            }
        });
        caller.start();
        await().atMost(PATIENCE).until(() -> caller.getState() == Thread.State.TIMED_WAITING);

        letGo.countDown();
        caller.join(PATIENCE.toMillis());
        holder.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);

        assertThat(result).as("taken once the holder let go, and the interrupt was put back")
            .containsExactly(true, true);
    }

    @Test
    void aLockThatStaysBusyIsGivenUpAfterTheTimeAllowedAndTheFlagIsKept() throws Exception {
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
        boolean[] result = new boolean[2];
        Thread caller = new Thread(() -> {
            Thread.currentThread().interrupt();
            result[0] = lock.tryLockThroughInterrupts(TimeUnit.MILLISECONDS.toNanos(50));
            result[1] = Thread.currentThread().isInterrupted();
        });

        caller.start();
        caller.join(PATIENCE.toMillis());
        letGo.countDown();

        assertThat(result).containsExactly(false, true);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(PATIENCE.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
