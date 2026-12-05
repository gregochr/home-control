package org.gregochr.home.platform.core.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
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
}
