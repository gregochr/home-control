package org.gregochr.home.platform.core.time;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;

class ClockWaiterTest {

    @Test
    void theClockWaiterDoesNotWaitForAMomentThatHasPassed() throws Exception {
        ManualClock clock = new ManualClock();
        ClockWaiter waiter = new ClockWaiter(clock);
        ReentrantLock lock = new ReentrantLock();
        Condition condition = lock.newCondition();
        lock.lock();
        try {
            assertThat(waiter.awaitUntil(condition, clock.instant())).isFalse();
            assertThat(waiter.awaitUntil(condition, clock.instant().minusSeconds(1))).isFalse();
        } finally {
            lock.unlock();
        }
    }

    @Test
    void theClockWaiterReturnsFalseWhenTheTimeRunsOut() throws Exception {
        ManualClock clock = new ManualClock();
        ClockWaiter waiter = new ClockWaiter(clock);
        ReentrantLock lock = new ReentrantLock();
        Condition condition = lock.newCondition();
        lock.lock();
        try {
            // The manual clock never moves, so the 30 ms of real waiting ends by the condition's own timeout.
            assertThat(waiter.awaitUntil(condition, clock.instant().plusMillis(30))).isFalse();
        } finally {
            lock.unlock();
        }
    }

    @Test
    void theClockWaiterReturnsTrueWhenItIsSignalled() throws Exception {
        ManualClock clock = new ManualClock();
        ClockWaiter waiter = new ClockWaiter(clock);
        ReentrantLock lock = new ReentrantLock();
        Condition condition = lock.newCondition();
        Instant farAway = clock.instant().plus(Duration.ofHours(1));
        java.util.concurrent.CompletableFuture<Boolean> result = new java.util.concurrent.CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            lock.lock();
            try {
                result.complete(waiter.awaitUntil(condition, farAway));
            } catch (InterruptedException e) {
                result.completeExceptionally(e);
            } finally {
                lock.unlock();
            }
        });

        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(20)).until(() -> {
            lock.lock();
            try {
                return lock.hasWaiters(condition);
            } finally {
                lock.unlock();
            }
        });
        lock.lock();
        try {
            condition.signalAll();
        } finally {
            lock.unlock();
        }

        assertThat(result.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
    }
}
