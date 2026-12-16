package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.gregochr.home.platform.core.ResourceId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** When the runner wakes, how long a point may run, and what the runner forgets: all on the manual clock. */
class RampTimingTest {

    private static final String RUNNING = "queue hue:rooms/lounge running";

    private RampRig rig;
    private ResourceId lounge;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge");
        lounge = QueueHarness.room("lounge");
    }

    private RampSpec dusk() {
        return rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 600_000));
    }

    private boolean healthy(String check) {
        return rig.h.liveness.evaluate().checks().get(check).healthy();
    }

    @Test
    void aPointThatRunsPastItsDeadlineAndTheLivenessMarginFailsTheRunningCheckAndLeavesNoOutcome() {
        rig.install("lounge", dusk());
        rig.pacer.next = view -> Optional.of(view.startTick());
        AtomicBoolean atTheLimit = new AtomicBoolean();
        AtomicBoolean pastTheLimit = new AtomicBoolean(true);
        rig.pointBehaviour = point -> {
            rig.advance(Duration.ofSeconds(59));
            atTheLimit.set(healthy(RUNNING));
            rig.advance(Duration.ofSeconds(2));
            pastTheLimit.set(healthy(RUNNING));
            return rig.landed(point);
        };
        rig.runner.wake();

        rig.h.runNext("lounge");

        assertThat(atTheLimit).as("inside 30 s of running plus the 30 s margin").isTrue();
        assertThat(pastTheLimit).as("past it is not").isFalse();
        assertThat(healthy(RUNNING)).isTrue();
        assertThat(rig.h.queues.outcomes().recent(null, null, 50)).isEmpty();
    }

    @Test
    void aFinishingPointWakesTheRunnerAtOnceForTheNextOne() {
        rig.install("lounge", dusk());
        rig.pacer.next = view -> Optional.of(view.startTick());
        rig.pointBehaviour = rig::landed;
        rig.advance(Duration.ofSeconds(100));
        rig.runner.wake();
        assertThat(rig.points).isEmpty();

        rig.h.runNext("lounge");
        assertThat(rig.points).hasSize(1);
        rig.advance(Duration.ZERO);
        rig.h.runNext("lounge");

        assertThat(rig.points).as("the point's finish left a wake due now").hasSize(2);
    }

    @Test
    void trackingARampWakesTheRunnerAtOnceAndNoLaterThanTheLongestSleep() {
        rig.pacer.next = view -> Optional.of(view.startTick() + Duration.ofMinutes(10).toNanos());
        rig.install("lounge", dusk());
        assertThat(rig.h.scheduler.pendingTasks()).isPositive();
        AtomicLong asked = new AtomicLong();
        rig.pacer.next = view -> {
            asked.incrementAndGet();
            return Optional.of(view.startTick() + Duration.ofMinutes(10).toNanos());
        };

        rig.advance(Duration.ZERO);
        assertThat(asked).as("the track woke it at once").hasPositiveValue();

        long before = asked.get();
        rig.advance(Duration.ofMillis(4_999));
        assertThat(asked).as("nothing before the longest sleep").hasValue(before);
        rig.advance(Duration.ofMillis(2));
        assertThat(asked.get()).as("a look at 5 s though nothing is due for ten minutes").isGreaterThan(before);
    }

    @Test
    void aPointIsDueAtItsTickAndNotAMomentBefore() {
        rig.install("lounge", dusk());
        rig.pacer.next = view -> Optional.of(view.startTick() + Duration.ofSeconds(2).toNanos());
        rig.advance(Duration.ofMillis(1_999));
        assertThat(rig.h.queues.queueFor(lounge).orElseThrow().headWaitingSince()).isEmpty();

        rig.advance(Duration.ofMillis(2));

        assertThat(rig.h.queues.queueFor(lounge).orElseThrow().headWaitingSince()).isPresent();
    }

    @Test
    void theNextPointKeepsItsOwnTickWhenThePreviousOneRanLate() {
        rig.install("lounge", dusk());
        rig.pointBehaviour = rig::landed;
        rig.pacer.next = view -> Optional.of(view.startTick() + Duration.ofSeconds(rig.points.size() + 1L).toNanos());
        rig.advance(Duration.ofSeconds(1));
        rig.advance(Duration.ofMillis(600));
        rig.h.runNext("lounge");
        assertThat(rig.points).hasSize(1);

        rig.advance(Duration.ofMillis(399));
        assertThat(rig.h.queues.queueFor(lounge).orElseThrow().headWaitingSince()).isEmpty();
        rig.advance(Duration.ofMillis(2));

        assertThat(rig.h.queues.queueFor(lounge).orElseThrow().headWaitingSince())
            .as("due at start + 2 s, however late the first ran").isPresent();
    }

    @Test
    void aTrackedRampThatIsNoLongerInstalledIsForgottenAtTheNextWake() {
        rig.install("lounge", dusk());
        rig.runner.track(lounge, new CommandId(new UUID(9, 9)));
        assertThat(rig.runner.tracking()).isEqualTo(2);

        rig.runner.wake();

        assertThat(rig.runner.tracking()).isEqualTo(1);
    }

    @Test
    void aNoopRampWithThenOffShowsTheEndExecutorItsFlagsWhenItsEndRuns() {
        RampSpec still = new RampSpec("still", "b", RampRig.plan(RampRig.GLIDING, 50, 50, 1_000), true,
            java.util.Set.of(), java.util.List.of());
        rig.install("lounge", still);
        AtomicBoolean thenOff = new AtomicBoolean();
        AtomicBoolean noop = new AtomicBoolean();
        rig.pointBehaviour = point -> {
            RampView view = rig.ramp("lounge").orElseThrow();
            thenOff.set(view.thenOff());
            noop.set(view.noop());
            return rig.landed(point);
        };

        rig.advance(Duration.ofSeconds(2));
        rig.h.runNext("lounge");

        assertThat(rig.points).extracting(RampPoint::kind).containsExactly(RampPoint.Kind.END);
        assertThat(thenOff).isTrue();
        assertThat(noop).isTrue();
    }
}
