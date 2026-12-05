package org.gregochr.home.platform.core.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

class ExecutorSchedulerTest {

    private final ScheduledExecutorService executor = mock(ScheduledExecutorService.class);
    private final ScheduledFuture<?> future = mock(ScheduledFuture.class);
    private final Runnable task = () -> { };

    @Test
    void scheduleHandsTheDelayInNanosecondsToTheExecutor() {
        doReturnFuture();
        new ExecutorScheduler(executor).schedule(task, Duration.ofMillis(1500));
        verify(executor).schedule(task, 1_500_000_000L, TimeUnit.NANOSECONDS);
        verifyNoMoreInteractions(executor);
    }

    @Test
    void scheduleAtFixedRateHandsBothTimesInNanosecondsToTheExecutor() {
        doReturnFuture();
        new ExecutorScheduler(executor).scheduleAtFixedRate(task, Duration.ofSeconds(2), Duration.ofMillis(250));
        verify(executor).scheduleAtFixedRate(task, 2_000_000_000L, 250_000_000L, TimeUnit.NANOSECONDS);
        verifyNoMoreInteractions(executor);
    }

    @Test
    void cancellingTheHandleCancelsTheFutureWithoutInterrupting() {
        doReturnFuture();
        ExecutorScheduler scheduler = new ExecutorScheduler(executor);
        scheduler.schedule(task, Duration.ofSeconds(1)).cancel();
        verify(future).cancel(false);
        scheduler.scheduleAtFixedRate(task, Duration.ofSeconds(1), Duration.ofSeconds(1)).cancel();
        verify(future, org.mockito.Mockito.times(2)).cancel(false);
    }

    @Test
    void aRealExecutorRunsTheTaskOnce() throws InterruptedException {
        ScheduledThreadPoolExecutor real = new ScheduledThreadPoolExecutor(1);
        try {
            CountDownLatch ran = new CountDownLatch(1);
            new ExecutorScheduler(real).schedule(ran::countDown, Duration.ofMillis(10));
            assertThat(ran.await(10, TimeUnit.SECONDS)).isTrue();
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
            assertThat(ranTwice.await(10, TimeUnit.SECONDS)).isTrue();
            handle.cancel();
            assertThat(real.getQueue()).isEmpty();
        } finally {
            real.shutdownNow();
        }
    }

    @Test
    void needsAnExecutor() {
        assertThatNullPointerException().isThrownBy(() -> new ExecutorScheduler(null)).withMessage("executor");
    }

    private void doReturnFuture() {
        when(executor.schedule(task, 1_500_000_000L, TimeUnit.NANOSECONDS)).thenAnswer(call -> future);
        when(executor.scheduleAtFixedRate(task, 2_000_000_000L, 250_000_000L, TimeUnit.NANOSECONDS))
            .thenAnswer(call -> future);
        when(executor.schedule(task, 1_000_000_000L, TimeUnit.NANOSECONDS)).thenAnswer(call -> future);
        when(executor.scheduleAtFixedRate(task, 1_000_000_000L, 1_000_000_000L, TimeUnit.NANOSECONDS))
            .thenAnswer(call -> future);
    }
}
