package org.gregochr.home.platform.core.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.awaitility.Awaitility;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;

class ClockWaiterTest {

    private final ClockWaiter waiter = new ClockWaiter();

    @Test
    void aDeadlineThatHasPassedIsNeverWaitedFor() throws Exception {
        ManualTicker ticker = new ManualTicker();
        RecordingCondition condition = new RecordingCondition(true);

        assertThat(waiter.awaitUntil(condition, Deadline.after(ticker, Duration.ZERO))).isFalse();
        assertThat(waiter.awaitUntil(condition, Deadline.after(ticker, Duration.ofSeconds(-1)))).isFalse();
        assertThat(waiter.awaitUntil(condition, Deadline.at(ticker, ticker.getAsLong() - 1))).isFalse();

        assertThat(condition.awaits).isEmpty();
    }

    @Test
    void aDeadlineOneNanosecondAwayIsWaitedFor() throws Exception {
        ManualTicker ticker = new ManualTicker();
        RecordingCondition condition = new RecordingCondition(false);

        assertThat(waiter.awaitUntil(condition, Deadline.at(ticker, ticker.getAsLong() + 1))).isFalse();

        assertThat(condition.awaits).containsExactly(new Await(1, TimeUnit.NANOSECONDS));
    }

    @Test
    void theWaitIsAsLongAsTheDeadlineSaysIsLeft() throws Exception {
        ManualTicker ticker = new ManualTicker();
        Deadline deadline = Deadline.after(ticker, Duration.ofSeconds(5));
        ticker.advance(Duration.ofSeconds(2));
        RecordingCondition condition = new RecordingCondition(false);

        assertThat(waiter.awaitUntil(condition, deadline)).isFalse();

        assertThat(condition.awaits).containsExactly(new Await(Duration.ofSeconds(3).toNanos(), TimeUnit.NANOSECONDS));
    }

    @Test
    void aWaitThatEndsEarlyIsReportedAsSuchAndLeavesTheDeadlineForTheCallerToCheck() throws Exception {
        ManualTicker ticker = new ManualTicker();
        Deadline deadline = Deadline.after(ticker, Duration.ofSeconds(5));
        RecordingCondition condition = new RecordingCondition(true);

        assertThat(waiter.awaitUntil(condition, deadline)).isTrue();

        assertThat(deadline.hasPassed()).isFalse();
    }

    @Test
    void aStepOfTheWallClockDoesNotChangeTheLengthOfAWait() throws Exception {
        ManualClock clock = new ManualClock();
        clock.coupleTicker(new ManualTicker());
        Deadline deadline = Deadline.after(clock.ticker(), Duration.ofSeconds(5));
        RecordingCondition forward = new RecordingCondition(false);
        RecordingCondition backward = new RecordingCondition(false);

        clock.jumpTo(clock.instant().plus(Duration.ofHours(1)));
        waiter.awaitUntil(forward, deadline);
        clock.jumpTo(clock.instant().minus(Duration.ofHours(2)));
        waiter.awaitUntil(backward, deadline);

        Await five = new Await(Duration.ofSeconds(5).toNanos(), TimeUnit.NANOSECONDS);
        assertThat(forward.awaits).containsExactly(five);
        assertThat(backward.awaits).containsExactly(five);
    }

    @Test
    void aSteppedWallClockDoesNotShortenOrLengthenAWaitOnTheSystemTicker() throws Exception {
        ManualClock clock = new ManualClock();
        Deadline deadline = Deadline.after(Ticker.system(), Duration.ofSeconds(5));
        RecordingCondition forward = new RecordingCondition(false);
        RecordingCondition backward = new RecordingCondition(false);

        clock.jumpTo(clock.instant().plus(Duration.ofHours(1)));
        waiter.awaitUntil(forward, deadline);
        clock.jumpTo(clock.instant().minus(Duration.ofHours(2)));
        waiter.awaitUntil(backward, deadline);

        assertThat(forward.awaits).singleElement().satisfies(await -> assertThat(await.amount())
            .isPositive().isLessThanOrEqualTo(Duration.ofSeconds(5).toNanos()));
        assertThat(backward.awaits).singleElement().satisfies(await -> assertThat(await.amount())
            .isPositive().isLessThanOrEqualTo(Duration.ofSeconds(5).toNanos()));
    }

    @Test
    void anInterruptIsPropagatedFromTheCondition() {
        ManualTicker ticker = new ManualTicker();
        Deadline deadline = Deadline.after(ticker, Duration.ofSeconds(5));

        assertThatThrownBy(() -> waiter.awaitUntil(new RecordingCondition(new InterruptedException("stop")), deadline))
            .isInstanceOf(InterruptedException.class).hasMessage("stop");
    }

    @Test
    void anInterruptedThreadIsNotWaitedForOnARealCondition() {
        ReentrantLock lock = new ReentrantLock();
        Condition condition = lock.newCondition();
        Deadline deadline = Deadline.after(Ticker.system(), Duration.ofHours(1));
        Thread.currentThread().interrupt();
        lock.lock();
        try {
            assertThatThrownBy(() -> waiter.awaitUntil(condition, deadline)).isInstanceOf(InterruptedException.class);
        } finally {
            lock.unlock();
        }
        assertThat(Thread.interrupted()).isFalse();
    }

    @Test
    void theClockWaiterReturnsFalseWhenTheTimeRunsOutOnTheSystemTicker() throws Exception {
        ReentrantLock lock = new ReentrantLock();
        Condition condition = lock.newCondition();
        Deadline deadline = Deadline.after(Ticker.system(), Duration.ofMillis(30));
        lock.lock();
        try {
            boolean signalled = waiter.awaitUntil(condition, deadline);
            while (signalled && !deadline.hasPassed()) {
                signalled = waiter.awaitUntil(condition, deadline);
            }
            assertThat(signalled).isFalse();
            assertThat(deadline.hasPassed()).isTrue();
        } finally {
            lock.unlock();
        }
    }

    @Test
    void theClockWaiterReturnsTrueWhenItIsSignalled() throws Exception {
        ReentrantLock lock = new ReentrantLock();
        Condition condition = lock.newCondition();
        Deadline farAway = Deadline.after(Ticker.system(), Duration.ofHours(1));
        CompletableFuture<Boolean> result = new CompletableFuture<>();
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

        Awaitility.await().atMost(Duration.ofSeconds(20)).until(() -> {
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

    private record Await(long amount, TimeUnit unit) {
    }

    /** A condition that records the timed waits it is asked for and answers them without waiting. */
    private static final class RecordingCondition implements Condition {

        private final List<Await> awaits = new ArrayList<>();
        private final boolean answer;
        private final InterruptedException failure;

        RecordingCondition(boolean answer) {
            this.answer = answer;
            this.failure = null;
        }

        RecordingCondition(InterruptedException failure) {
            this.answer = false;
            this.failure = failure;
        }

        @Override
        public boolean await(long time, TimeUnit unit) throws InterruptedException {
            awaits.add(new Await(time, unit));
            if (failure != null) {
                throw failure;
            }
            return answer;
        }

        @Override
        public void await() {
            throw new AssertionError("untimed await");
        }

        @Override
        public void awaitUninterruptibly() {
            throw new AssertionError("uninterruptible await");
        }

        @Override
        public long awaitNanos(long nanosTimeout) {
            throw new AssertionError("awaitNanos");
        }

        @Override
        public boolean awaitUntil(Date deadline) {
            throw new AssertionError("awaitUntil");
        }

        @Override
        public void signal() {
            throw new AssertionError("signal");
        }

        @Override
        public void signalAll() {
            throw new AssertionError("signalAll");
        }
    }
}
