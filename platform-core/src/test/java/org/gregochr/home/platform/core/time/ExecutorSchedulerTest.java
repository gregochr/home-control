package org.gregochr.home.platform.core.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class ExecutorSchedulerTest {

    /** Records what it is asked to schedule instead of scheduling it. */
    private static final class RecordingExecutor extends ScheduledThreadPoolExecutor {
        private final ScheduledFuture<?> future = mock(ScheduledFuture.class);
        private final List<String> calls = new ArrayList<>();
        private Runnable lastTask;

        RecordingExecutor() {
            super(1);
        }

        @Override
        public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
            calls.add("schedule " + delay + " " + unit);
            lastTask = command;
            return future;
        }

        @Override
        public ScheduledFuture<?> scheduleAtFixedRate(Runnable command, long initialDelay, long period,
                TimeUnit unit) {
            calls.add("rate " + initialDelay + " " + period + " " + unit);
            lastTask = command;
            return future;
        }
    }

    @Test
    void scheduleHandsTheDelayInNanosecondsToTheExecutor() {
        RecordingExecutor executor = new RecordingExecutor();
        AtomicInteger ran = new AtomicInteger();
        new ExecutorScheduler(executor).schedule(ran::incrementAndGet, Duration.ofMillis(1500));
        assertThat(executor.calls).containsExactly("schedule 1500000000 NANOSECONDS");
        executor.lastTask.run();
        assertThat(ran).hasValue(1);
        executor.shutdownNow();
    }

    @Test
    void scheduleAtFixedRateHandsBothTimesInNanosecondsToTheExecutor() {
        RecordingExecutor executor = new RecordingExecutor();
        AtomicInteger ran = new AtomicInteger();
        new ExecutorScheduler(executor).scheduleAtFixedRate(ran::incrementAndGet, Duration.ofSeconds(2),
            Duration.ofMillis(250));
        assertThat(executor.calls).containsExactly("rate 2000000000 250000000 NANOSECONDS");
        executor.lastTask.run();
        assertThat(ran).hasValue(1);
        executor.shutdownNow();
    }

    @Test
    void cancellingTheHandleCancelsTheFutureWithoutInterrupting() {
        RecordingExecutor executor = new RecordingExecutor();
        ExecutorScheduler scheduler = new ExecutorScheduler(executor);
        scheduler.schedule(() -> { }, Duration.ofSeconds(1)).cancel();
        verify(executor.future).cancel(false);
        scheduler.scheduleAtFixedRate(() -> { }, Duration.ofSeconds(1), Duration.ofSeconds(1)).cancel();
        verify(executor.future, times(2)).cancel(false);
        executor.shutdownNow();
    }

    @Test
    void aRealExecutorRunsTheTaskOnce() throws InterruptedException {
        ScheduledThreadPoolExecutor real = new ScheduledThreadPoolExecutor(1);
        try {
            CountDownLatch ran = new CountDownLatch(1);
            new ExecutorScheduler(real).schedule(ran::countDown, Duration.ofMillis(10));
            assertThat(ran.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        } finally {
            real.shutdownNow();
        }
    }

    @Test
    void aRealExecutorRepeatsAndStopsWhenCancelled() throws InterruptedException {
        ScheduledThreadPoolExecutor real = new ScheduledThreadPoolExecutor(1);
        real.setRemoveOnCancelPolicy(true);
        try {
            CountDownLatch ranTwice = new CountDownLatch(2);
            ScheduledHandle handle = new ExecutorScheduler(real).scheduleAtFixedRate(ranTwice::countDown,
                Duration.ofMillis(5), Duration.ofMillis(5));
            assertThat(ranTwice.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
            handle.cancel();
            assertThat(real.getQueue()).isEmpty();
        } finally {
            real.shutdownNow();
        }
    }

    @Test
    void aPeriodicTaskThatThrowsKeepsRunningAndIsLoggedAtError() {
        ScheduledThreadPoolExecutor real = new ScheduledThreadPoolExecutor(1);
        Logger logger = (Logger) LoggerFactory.getLogger(ExecutorScheduler.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            AtomicInteger runs = new AtomicInteger();
            ScheduledHandle handle = new ExecutorScheduler(real).scheduleAtFixedRate(() -> {
                if (runs.incrementAndGet() == 1) {
                    throw new IllegalStateException("first run fails");
                }
            }, Duration.ofMillis(5), Duration.ofMillis(5));
            await().atMost(PATIENCE).untilAsserted(() -> assertThat(runs.get()).isGreaterThanOrEqualTo(3));
            handle.cancel();
            assertThat(logs.list).hasSize(1);
            ILoggingEvent logged = logs.list.get(0);
            assertThat(logged.getLevel()).isEqualTo(Level.ERROR);
            assertThat(logged.getThrowableProxy().getMessage()).isEqualTo("first run fails");
        } finally {
            logger.detachAppender(logs);
            real.shutdownNow();
        }
    }

    @Test
    void anErrorFromAOneShotTaskIsLoggedAndSwallowedToo() {
        ScheduledThreadPoolExecutor real = new ScheduledThreadPoolExecutor(1);
        try {
            AtomicInteger after = new AtomicInteger();
            ExecutorScheduler scheduler = new ExecutorScheduler(real);
            scheduler.schedule(() -> {
                throw new AssertionError("an Error, not an Exception");
            }, Duration.ofMillis(1));
            scheduler.schedule(after::incrementAndGet, Duration.ofMillis(5));
            await().atMost(PATIENCE).untilAsserted(() -> assertThat(after).hasValue(1));
        } finally {
            real.shutdownNow();
        }
    }

    @Test
    void needsAnExecutorAndTasks() {
        assertThatNullPointerException().isThrownBy(() -> new ExecutorScheduler(null)).withMessage("executor");
        ScheduledThreadPoolExecutor real = new ScheduledThreadPoolExecutor(1);
        try {
            ExecutorScheduler scheduler = new ExecutorScheduler(real);
            assertThatNullPointerException().isThrownBy(() -> scheduler.schedule(null, Duration.ZERO))
                .withMessage("task");
        } finally {
            real.shutdownNow();
        }
    }
}
