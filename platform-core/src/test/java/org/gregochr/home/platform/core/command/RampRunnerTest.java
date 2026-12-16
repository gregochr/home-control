package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.RampState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RampRunnerTest {

    private RampRig rig;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge");
    }

    @Test
    void aRampStartsAsOngoingAndIsInstalledAtTheBoundaryOfTheStarter() {
        CommandId id = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));

        assertThat(rig.ramp("lounge")).isPresent();
        assertThat(rig.h.queues.status(id).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.RUNNING);
        RampState state = rig.h.state("lounge").ramp();
        assertThat(state).isNotNull();
        assertThat(state.rampKey()).isEqualTo("dusk");
        assertThat(state.endAt()).isAfterOrEqualTo(state.startAt());
        assertThat(rig.h.state("lounge").pendingCommandId()).isNull();
    }

    @Test
    void aWakeIssuesAPointAndTheEndSettlesTheRampSucceeded() {
        CommandId id = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        rig.pacer.next = ramp -> Optional.of(ramp.startTick());

        rig.tick("lounge");

        assertThat(rig.points).extracting(RampPoint::kind).containsExactly(RampPoint.Kind.STEP);
        assertThat(rig.ramp("lounge").orElseThrow().armed()).isTrue();

        rig.pacer.next = ramp -> Optional.empty();
        rig.advance(Duration.ofSeconds(61));
        rig.tick("lounge");

        assertThat(rig.points).extracting(RampPoint::kind).containsExactly(RampPoint.Kind.STEP, RampPoint.Kind.END);
        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.h.state("lounge").ramp()).isNull();
        assertThat(rig.runner.tracking()).isZero();
    }

    @Test
    void aRampWithoutARunnerFailsInternally() {
        QueueHarness bare = new QueueHarness("lounge");
        bare.behaviour = (command, context) -> new Outcome.Ongoing(new RampStart("k", "f",
            RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), java.time.Instant.EPOCH, 0L, 80, false, false,
            java.util.Set.of(), List.of()));

        CommandId id = bare.enqueue("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        bare.runNext("lounge");

        assertThat(bare.outcome(id)).isInstanceOf(Outcome.Failed.class);
        assertThat(bare.state("lounge").ramp()).isNull();
    }

    @Test
    void cancelReasonIsRecordedWhenAnOverridingCommandIsAccepted() {
        CommandId id = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));

        CommandId off = rig.h.enqueue("lounge", TestSpecs.off());

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.OVERRIDDEN, off));
        assertThat(rig.ramp("lounge")).isEmpty();
    }

    @Test
    void aRampOnAnOfflineDeviceIssuesNoPointUntilItIsBack() {
        rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        rig.pacer.next = ramp -> Optional.of(ramp.startTick());
        rig.h.offline.add(QueueHarness.room("lounge"));

        rig.tick("lounge");
        assertThat(rig.points).isEmpty();

        rig.h.offline.clear();
        rig.tick("lounge");
        assertThat(rig.points).hasSize(1);
    }

    @Test
    void anOutageThatOutlastsTheEndAndItsGraceCancelsTheRampAsDeviceOffline() {
        CommandId id = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        rig.h.offline.add(QueueHarness.room("lounge"));

        rig.advance(Duration.ofSeconds(100));
        assertThat(rig.ramp("lounge")).as("inside the end's grace").isPresent();

        rig.advance(Duration.ofSeconds(30));

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.DEVICE_OFFLINE, null));
        assertThat(rig.runner.tracking()).isZero();
    }

    @Test
    void aResourceThatHasGoneCancelsItsRamp() {
        CommandId id = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        rig.h.store.update(QueueHarness.room("lounge"), state -> state.withReported(GoneState.of("lounge")));

        rig.runner.wake();

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.RESOURCE_GONE, null));
    }

    @Test
    void thePacerChoosesWhichDueRampsMayIssueAndTheRestAreTriedAgainSoon() {
        RampRig two = new RampRig("lounge", "kitchen");
        two.install("lounge", two.spec("a", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        two.install("kitchen", two.spec("b", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        two.pacer.next = ramp -> Optional.of(ramp.startTick());
        two.pacer.budget = 1;

        two.runner.wake();

        assertThat(two.h.queues.queueFor(QueueHarness.room("lounge")).orElseThrow().headWaitingSince()).isPresent();
        assertThat(two.h.queues.queueFor(QueueHarness.room("kitchen")).orElseThrow().headWaitingSince()).isEmpty();
        two.h.runNext("lounge");
        two.advance(Duration.ofMillis(300));
        assertThat(two.h.queues.queueFor(QueueHarness.room("kitchen")).orElseThrow().headWaitingSince()).isPresent();
    }

    @Test
    void aPacerThatThrowsDoesNotStopTheRunnerWaking() {
        rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        rig.pacer.next = ramp -> {
            throw new IllegalStateException("broken pacer");
        };

        rig.runner.wake();
        assertThat(rig.points).isEmpty();
        rig.pacer.next = ramp -> Optional.of(ramp.startTick());
        rig.advance(Duration.ofMillis(300));

        assertThat(rig.h.queues.queueFor(QueueHarness.room("lounge")).orElseThrow().headWaitingSince()).isPresent();
    }

    @Test
    void stoppingAbandonsEveryRampClearsItsStateAndIssuesNoMorePoints() {
        CommandId id = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        rig.pacer.next = ramp -> Optional.of(ramp.startTick());

        rig.runner.stop();
        rig.runner.stop();
        rig.runner.wake();
        rig.runner.track(QueueHarness.room("lounge"), id);
        rig.runner.poke();

        assertThat(rig.h.outcome(id)).isInstanceOf(Outcome.Abandoned.class);
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.h.state("lounge").ramp()).isNull();
        assertThat(rig.runner.tracking()).isZero();
        assertThat(rig.runner.stopped()).isTrue();
        assertThat(rig.points).isEmpty();
        assertThat(rig.h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void aRunnerThatHasNotWokenForThirtySecondsIsReportedUnhealthyOnlyWhileItHasRamps() {
        assertThat(rig.h.liveness.evaluate().healthy()).isTrue();
        rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        rig.h.clock.advance(Duration.ofSeconds(29));
        assertThat(rig.h.liveness.evaluate().healthy()).isTrue();

        rig.h.clock.advance(Duration.ofSeconds(2));

        assertThat(rig.h.liveness.evaluate().healthy()).isFalse();
        assertThat(rig.h.liveness.evaluate().checks().get("ramps").reason()).contains("has not woken");
    }

    @Test
    void aSecondRunnerOnTheSameQueuesIsRefused() {
        assertThatThrownBy(() -> new RampRunner(rig.h.queues, rig.h.deps,
            rig.pacer, RampWatch.NEVER)).isInstanceOf(IllegalStateException.class);
    }
}
