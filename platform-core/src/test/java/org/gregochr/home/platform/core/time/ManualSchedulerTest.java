package org.gregochr.home.platform.core.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;

/** Tests the test fixture itself, because every other test trusts it. */
class ManualSchedulerTest {

    private final ManualScheduler scheduler = new ManualScheduler();
    private final List<String> log = new ArrayList<>();

    @Test
    void clockStartsAtTheDefaultAndOnlyMovesWhenAdvanced() {
        assertThat(scheduler.clock().instant()).isEqualTo(ManualClock.DEFAULT_START);
        scheduler.advance(Duration.ofSeconds(3));
        assertThat(scheduler.clock().instant()).isEqualTo(ManualClock.DEFAULT_START.plusSeconds(3));
    }

    @Test
    void clockRefusesToRunBackwards() {
        assertThatIllegalArgumentException().isThrownBy(() -> scheduler.clock().advance(Duration.ofSeconds(-1)));
    }

    @Test
    void clockIsUtcAndIgnoresZones() {
        ManualClock clock = new ManualClock(Instant.EPOCH);
        assertThat(clock.getZone().getId()).isEqualTo("Z");
        assertThat(clock.withZone(java.time.ZoneId.of("Europe/London"))).isSameAs(clock);
        assertThat(clock.instant()).isEqualTo(Instant.EPOCH);
    }

    @Test
    void aTaskRunsExactlyWhenItIsDue() {
        scheduler.schedule(() -> log.add("ran"), Duration.ofSeconds(5));
        scheduler.advance(Duration.ofMillis(4999));
        assertThat(log).isEmpty();
        scheduler.advance(Duration.ofMillis(1));
        assertThat(log).containsExactly("ran");
        scheduler.advance(Duration.ofSeconds(60));
        assertThat(log).containsExactly("ran");
    }

    @Test
    void tasksRunInTimeOrderThenSchedulingOrder() {
        scheduler.schedule(() -> log.add("c"), Duration.ofSeconds(3));
        scheduler.schedule(() -> log.add("a1"), Duration.ofSeconds(1));
        scheduler.schedule(() -> log.add("a2"), Duration.ofSeconds(1));
        scheduler.schedule(() -> log.add("b"), Duration.ofSeconds(2));
        scheduler.advance(Duration.ofSeconds(10));
        assertThat(log).containsExactly("a1", "a2", "b", "c");
    }

    @Test
    void theClockReadsTheDueTimeWhileATaskRuns() {
        List<Instant> seen = new ArrayList<>();
        scheduler.schedule(() -> seen.add(scheduler.clock().instant()), Duration.ofSeconds(2));
        scheduler.advance(Duration.ofSeconds(10));
        assertThat(seen).containsExactly(ManualClock.DEFAULT_START.plusSeconds(2));
        assertThat(scheduler.clock().instant()).isEqualTo(ManualClock.DEFAULT_START.plusSeconds(10));
    }

    @Test
    void tasksScheduledByTasksRunInTheSameAdvanceWhenDue() {
        scheduler.schedule(() -> {
            log.add("first");
            scheduler.schedule(() -> log.add("second"), Duration.ofSeconds(2));
            scheduler.schedule(() -> log.add("too late"), Duration.ofSeconds(20));
        }, Duration.ofSeconds(1));
        scheduler.advance(Duration.ofSeconds(5));
        assertThat(log).containsExactly("first", "second");
        assertThat(scheduler.pendingTasks()).isEqualTo(1);
    }

    @Test
    void aFixedRateTaskRepeatsOnItsPeriod() {
        scheduler.scheduleAtFixedRate(() -> log.add("tick"), Duration.ofSeconds(5), Duration.ofSeconds(5));
        scheduler.advance(Duration.ofSeconds(4));
        assertThat(log).isEmpty();
        scheduler.advance(Duration.ofSeconds(16));
        assertThat(log).hasSize(4);
    }

    @Test
    void cancellingStopsARepeatingTaskEvenFromInsideIt() {
        ScheduledHandle[] handle = new ScheduledHandle[1];
        handle[0] = scheduler.scheduleAtFixedRate(() -> {
            log.add("tick");
            if (log.size() == 2) {
                handle[0].cancel();
            }
        }, Duration.ofSeconds(1), Duration.ofSeconds(1));
        scheduler.advance(Duration.ofSeconds(10));
        assertThat(log).hasSize(2);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void cancellingBeforeItIsDueStopsATask() {
        ScheduledHandle handle = scheduler.schedule(() -> log.add("ran"), Duration.ofSeconds(1));
        handle.cancel();
        scheduler.advance(Duration.ofSeconds(5));
        assertThat(log).isEmpty();
    }

    @Test
    void aThrowingTaskDoesNotStopItsLaterRunsOrOtherTasks() {
        scheduler.scheduleAtFixedRate(() -> {
            log.add("tick");
            if (log.size() == 1) {
                throw new IllegalStateException("first run fails");
            }
        }, Duration.ofSeconds(1), Duration.ofSeconds(1));
        scheduler.schedule(() -> log.add("other"), Duration.ofMillis(1500));
        scheduler.advance(Duration.ofSeconds(3));
        assertThat(log).containsExactly("tick", "other", "tick", "tick");
        assertThat(scheduler.failures()).singleElement().isInstanceOf(IllegalStateException.class);
        assertThat(scheduler.clock().instant()).isEqualTo(ManualClock.DEFAULT_START.plusSeconds(3));
    }

    @Test
    void aTaskScheduledByAnotherThreadAtTheMomentTheClockMovesToTheTargetIsNeverLeftBehindTheClock()
            throws Exception {
        ExecutorService other = Executors.newSingleThreadExecutor();
        AtomicReference<Future<?>> scheduling = new AtomicReference<>();
        AtomicReference<Thread> scheduler2 = new AtomicReference<>();
        scheduler.clock().beforeNextAdvance(() -> {
            scheduling.set(other.submit(() -> {
                scheduler2.set(Thread.currentThread());
                scheduler.schedule(() -> log.add("late"), Duration.ofSeconds(1));
            }));
            await().atMost(PATIENCE).until(() -> scheduling.get().isDone() || isBlocked(scheduler2));
        });

        scheduler.advance(Duration.ofSeconds(10));
        scheduling.get().get(PATIENCE.toSeconds(), TimeUnit.SECONDS);

        // Scheduled before the move it would be due at +1 s, behind a clock already at +10 s, and the next advance
        // would run it at once. Scheduled after it, it is due at +11 s.
        scheduler.advance(Duration.ofMillis(1));
        assertThat(log).isEmpty();
        scheduler.advance(Duration.ofSeconds(1));
        assertThat(log).containsExactly("late");
        other.shutdown();
    }

    private static boolean isBlocked(AtomicReference<Thread> thread) {
        return thread.get() != null && thread.get().getState() == Thread.State.BLOCKED;
    }

    @Test
    void aTaskScheduledByAnotherThreadWhileATaskRunsIsRunInTheSameAdvanceIfItIsDueByTheTarget() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch scheduled = new CountDownLatch(1);
        scheduler.schedule(() -> {
            running.countDown();
            awaitQuietly(scheduled);
            log.add("first");
        }, Duration.ofSeconds(5));
        ExecutorService other = Executors.newVirtualThreadPerTaskExecutor();
        Future<?> scheduling = other.submit(() -> {
            awaitQuietly(running);
            scheduler.schedule(() -> log.add("second"), Duration.ofSeconds(1));
            scheduled.countDown();
        });

        scheduler.advance(Duration.ofSeconds(10));
        scheduling.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);

        assertThat(log).containsExactly("first", "second");
        assertThat(scheduler.clock().instant()).isEqualTo(ManualClock.DEFAULT_START.plusSeconds(10));
        assertThat(scheduler.pendingTasks()).isZero();
        other.shutdown();
    }

    @Test
    void aTaskScheduledDuringAnAdvanceBeyondTheTargetWaitsForALaterAdvance() throws Exception {
        scheduler.schedule(() -> scheduler.schedule(() -> log.add("later"), Duration.ofSeconds(8)),
            Duration.ofSeconds(5));

        scheduler.advance(Duration.ofSeconds(10));
        assertThat(log).isEmpty();
        scheduler.advance(Duration.ofSeconds(3));

        assertThat(log).containsExactly("later");
    }

    @Test
    void twoAdvancesAtOnceNeitherFailNorLetTheClockRunBackwards() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch otherDone = new CountDownLatch(1);
        scheduler.schedule(() -> {
            running.countDown();
            awaitQuietly(otherDone);
        }, Duration.ofSeconds(5));
        ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
        Future<?> first = threads.submit(() -> scheduler.advance(Duration.ofSeconds(10)));
        assertThat(running.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();

        scheduler.advance(Duration.ofSeconds(20));
        otherDone.countDown();
        first.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);

        assertThat(scheduler.failures()).isEmpty();
        assertThat(scheduler.clock().instant()).isEqualTo(ManualClock.DEFAULT_START.plusSeconds(25));
        threads.shutdown();
    }

    @Test
    void aTaskDueInThePastWhenTakenDoesNotMoveTheClockBackwards() {
        scheduler.clock().jumpTo(ManualClock.DEFAULT_START.plusSeconds(100));
        scheduler.schedule(() -> log.add("ran"), Duration.ofSeconds(1));
        scheduler.clock().jumpTo(ManualClock.DEFAULT_START.plusSeconds(500));

        scheduler.advance(Duration.ofSeconds(1));

        assertThat(log).containsExactly("ran");
        assertThat(scheduler.clock().instant()).isEqualTo(ManualClock.DEFAULT_START.plusSeconds(501));
    }

    @Test
    void whenATickerIsCoupledAForwardStepOfTheWallClockFiresNoTimer() {
        ManualTicker ticker = new ManualTicker();
        scheduler.clock().coupleTicker(ticker);
        scheduler.schedule(() -> log.add("ran"), Duration.ofSeconds(5));

        scheduler.clock().jumpTo(scheduler.clock().instant().plus(Duration.ofHours(1)));
        scheduler.advance(Duration.ofSeconds(5).minusNanos(1));
        assertThat(log).isEmpty();
        assertThat(ticker.getAsLong()).isEqualTo(7_000_000_000L + Duration.ofSeconds(5).toNanos() - 1);

        scheduler.advance(Duration.ofNanos(1));
        assertThat(log).containsExactly("ran");
        assertThat(ticker.getAsLong()).isEqualTo(7_000_000_000L + Duration.ofSeconds(5).toNanos());
    }

    @Test
    void whenATickerIsCoupledABackwardStepOfTheWallClockDelaysNoTimer() {
        ManualTicker ticker = new ManualTicker();
        scheduler.clock().coupleTicker(ticker);
        scheduler.schedule(() -> log.add("ran"), Duration.ofSeconds(5));

        scheduler.clock().jumpTo(scheduler.clock().instant().minus(Duration.ofDays(1)));
        scheduler.advance(Duration.ofSeconds(5));

        assertThat(log).containsExactly("ran");
    }

    @Test
    void whenATickerIsCoupledATimerIsDueAfterItsDelayFromTheTickerNotFromTheWallClock() {
        scheduler.clock().coupleTicker(new ManualTicker());
        scheduler.clock().jumpTo(scheduler.clock().instant().plus(Duration.ofHours(3)));
        scheduler.schedule(() -> log.add("ran"), Duration.ofSeconds(2));

        scheduler.advance(Duration.ofSeconds(2).minusNanos(1));
        assertThat(log).isEmpty();
        scheduler.advance(Duration.ofNanos(1));
        assertThat(log).containsExactly("ran");
    }

    @Test
    void whenATickerIsCoupledAFixedRateTaskKeepsItsPeriodAcrossAStepOfTheWallClock() {
        ManualTicker ticker = new ManualTicker();
        scheduler.clock().coupleTicker(ticker);
        scheduler.scheduleAtFixedRate(() -> log.add("tick"), Duration.ofSeconds(1), Duration.ofSeconds(1));

        scheduler.advance(Duration.ofSeconds(2));
        scheduler.clock().jumpTo(scheduler.clock().instant().plus(Duration.ofHours(1)));
        scheduler.advance(Duration.ofMillis(999));
        assertThat(log).hasSize(2);
        scheduler.advance(Duration.ofMillis(1));

        assertThat(log).hasSize(3);
    }

    @Test
    void whenATickerIsCoupledTheWallClockReadsTheDueTimeWhileATaskRunsOnTheTickerAxis() {
        ManualTicker ticker = new ManualTicker();
        scheduler.clock().coupleTicker(ticker);
        List<Long> readings = new ArrayList<>();
        scheduler.schedule(() -> readings.add(ticker.getAsLong()), Duration.ofSeconds(3));

        scheduler.advance(Duration.ofSeconds(10));

        assertThat(readings).containsExactly(7_000_000_000L + Duration.ofSeconds(3).toNanos());
        assertThat(ticker.getAsLong()).isEqualTo(7_000_000_000L + Duration.ofSeconds(10).toNanos());
    }

    @Test
    void withASeparateTickerTheSchedulerKeepsTimeOnTheClockAndLeavesTheTickerAlone() {
        ManualTicker ticker = new ManualTicker();
        scheduler.clock().tickWith(ticker);
        scheduler.schedule(() -> log.add("ran"), Duration.ofSeconds(5));

        scheduler.advance(Duration.ofSeconds(5));

        assertThat(log).containsExactly("ran");
        assertThat(ticker.getAsLong()).isEqualTo(7_000_000_000L);
        assertThat(scheduler.clock().instant()).isEqualTo(ManualClock.DEFAULT_START.plusSeconds(5));
    }

    @Test
    void couplingATickerAfterATaskWasScheduledIsRefusedRatherThanMixingTimeAxes() {
        scheduler.schedule(() -> log.add("ran"), Duration.ofSeconds(5));
        scheduler.clock().coupleTicker(new ManualTicker());

        assertThatIllegalStateException().isThrownBy(() -> scheduler.advance(Duration.ofSeconds(5)))
            .withMessageContaining("coupled after tasks");
        assertThatIllegalStateException().isThrownBy(() -> scheduler.schedule(() -> log.add("late"), Duration.ZERO));
        assertThat(log).isEmpty();
    }

    @Test
    void couplingATickerBeforeTheFirstTaskAndAdvancingWithNoTasksIsFine() {
        scheduler.advance(Duration.ofSeconds(1));
        scheduler.clock().coupleTicker(new ManualTicker());
        scheduler.schedule(() -> log.add("ran"), Duration.ofSeconds(1));

        scheduler.advance(Duration.ofSeconds(1));

        assertThat(log).containsExactly("ran");
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
