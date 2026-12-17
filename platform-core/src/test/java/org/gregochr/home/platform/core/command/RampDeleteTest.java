package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.BeforeEach;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.junit.jupiter.api.Test;

/** {@code DELETE}: it cancels at once, holds a device that glides, and refuses past the commit point (STEP-9 2.9). */
class RampDeleteTest {

    private RampRig rig;
    private ResourceId lounge;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge");
        lounge = QueueHarness.room("lounge");
        rig.pacer.next = view -> Optional.of(view.startTick());
    }

    private CommandId installGliding() {
        return rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
    }

    /** A point whose device-side transition has far to go, as a long Hue transition does. */
    private void landsFarAhead() {
        rig.pointBehaviour = point -> {
            if (point.kind() == RampPoint.Kind.HOLD) {
                return new Outcome.Succeeded(false, null);
            }
            long now = rig.h.deps.ticker().getAsLong();
            return new Outcome.Succeeded(false, new PointApplied(rig.h.queues.ledger().ramp(lounge).orElseThrow()
                .unitsAt(now), null, false, now + Duration.ofSeconds(10).toNanos()));
        };
    }

    @Test
    void deletingAGlidingRampHoldsTheDeviceWhereItIsAndTheHoldRunsWithTheRampsFamily() {
        CommandId id = installGliding();
        landsFarAhead();
        rig.tick("lounge");
        rig.advance(Duration.ofSeconds(6));

        RampCommands.Cancellation result = RampCommands.cancel(rig.h.queues, lounge, "dusk");

        assertThat(result).isInstanceOfSatisfying(RampCommands.Cancellation.Cancelled.class, cancelled -> {
            assertThat(cancelled.status().outcome()).isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
            assertThat(cancelled.status().clientId()).isEqualTo("test-client");
            assertThat(cancelled.status().enqueuedAt()).isNotNull();
        });
        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.h.state("lounge").ramp()).isNull();
        rig.h.runNext("lounge");
        RampPoint hold = rig.points.getLast();
        assertThat(hold.kind()).isEqualTo(RampPoint.Kind.HOLD);
        assertThat(hold.name()).isEqualTo("ramp-hold");
        assertThat(hold.target()).isPresent();
        assertThat(hold.target().orElseThrow().family()).isEqualTo(CommandFamily.of(RampRig.LIGHTING));
        assertThat(hold.family()).isEmpty();
        assertThat(hold.onRamp(CommandFamily.of(RampRig.LIGHTING))).isSameAs(RampEffect.NONE);
    }

    @Test
    void theHoldOfARampThatChangesTheLevelSetsTheLevelAndOneThatDoesNotLeavesItAlone() {
        rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        landsFarAhead();
        rig.tick("lounge");
        rig.advance(Duration.ofSeconds(6));
        RampCommands.cancel(rig.h.queues, lounge, "dusk");
        rig.h.runNext("lounge");
        assertThat(rig.points.getLast().target().orElseThrow().sendsLevel()).isTrue();

        RampPlan colourOnly = RampPlan.ofValues(Curve.LINEAR, RampRig.GLIDING, 40, 40, 454, 250, 60_000);
        rig.install("lounge", rig.spec("glow", colourOnly));
        rig.tick("lounge");
        rig.advance(Duration.ofSeconds(6));
        RampCommands.cancel(rig.h.queues, lounge, "glow");
        rig.h.runNext("lounge");

        assertThat(rig.points.getLast().target().orElseThrow().sendsLevel()).isFalse();
    }

    @Test
    void deletingARampWhoseDeviceIsNotGlidingFarAheadMakesNoHold() {
        installGliding();
        rig.tick("lounge");

        RampCommands.cancel(rig.h.queues, lounge, null);

        assertThat(rig.h.runNext("lounge")).as("nothing is queued").isFalse();
        assertThat(rig.points.stream().map(RampPoint::kind)).doesNotContain(RampPoint.Kind.HOLD);
    }

    @Test
    void aSteppedDeviceIsNeverHeld() {
        rig.install("lounge", rig.spec("sleep", RampRig.plan(RampRig.STEPPED, 40, 0, 60_000)));
        landsFarAhead();
        rig.tick("lounge");

        RampCommands.cancel(rig.h.queues, lounge, null);

        assertThat(rig.h.runNext("lounge")).isFalse();
    }

    @Test
    void aCommandOfTheFamilyAcceptedAfterTheHoldSupersedesItAndTheHoldNeverRuns() {
        installGliding();
        landsFarAhead();
        rig.tick("lounge");
        RampCommands.cancel(rig.h.queues, lounge, null);
        int before = rig.points.size();

        rig.h.enqueue("lounge", FakeCommandSpec.named("nudge").family(RampRig.LIGHTING).build());
        rig.h.runNext("lounge");
        rig.h.runNext("lounge");

        assertThat(rig.points).as("the hold was dropped without running").hasSize(before);
    }

    @Test
    void shutdownDropsTheHoldSoItNeverRunsAndItsCommandIsSettled() {
        installGliding();
        landsFarAhead();
        rig.tick("lounge");
        RampCommands.cancel(rig.h.queues, lounge, null);
        int before = rig.points.size();
        ResourceQueue queue = rig.h.queues.requireQueue(lounge);
        assertThat(queue.underLock(() -> queue.lane().noPoints())).as("the hold is queued").isFalse();

        rig.h.queues.shutdown(Duration.ZERO);
        rig.h.runNext("lounge");

        assertThat(queue.underLock(() -> queue.lane().noPoints())).as("the hold was dropped").isTrue();
        assertThat(rig.points).as("and it never ran").hasSize(before);
        assertThat(rig.h.queues.ledger().ramp(lounge)).isEmpty();
    }

    @Test
    void aHoldRunningWhenSupersededIsFencedForItsExecutor() {
        installGliding();
        landsFarAhead();
        rig.tick("lounge");
        RampCommands.cancel(rig.h.queues, lounge, null);
        AtomicBoolean fencedWhileRunning = new AtomicBoolean();
        rig.pointBehaviour = point -> {
            rig.h.enqueue("lounge", FakeCommandSpec.named("nudge").family(RampRig.LIGHTING).build());
            fencedWhileRunning.set(point.fenced());
            return new Outcome.Succeeded(false, null);
        };

        rig.h.runNext("lounge");

        assertThat(rig.points.getLast().kind()).isEqualTo(RampPoint.Kind.HOLD);
        assertThat(fencedWhileRunning).as("fenced while it runs").isTrue();
    }

    @Test
    void aCancelOnceTheQueuesStopAcceptingIsRefusedAsShuttingDown() {
        installGliding();
        rig.h.queues.shutdown(Duration.ofMillis(10));

        assertThatThrownBy(() -> RampCommands.cancel(rig.h.queues, lounge, null))
            .isInstanceOfSatisfying(CommandRejectedException.class,
                e -> assertThat(e.problem().type()).isEqualTo(ProblemType.SHUTTING_DOWN));
    }

    @Test
    void aKeyThatDoesNotMatchOrNoRampIsNoRampAndAnUnknownResourceIsRejected() {
        assertThat(RampCommands.cancel(rig.h.queues, lounge, null))
            .isInstanceOf(RampCommands.Cancellation.NoRamp.class);
        installGliding();

        assertThat(RampCommands.cancel(rig.h.queues, lounge, "other")).isInstanceOf(RampCommands.Cancellation.NoRamp
            .class);
        assertThat(rig.ramp("lounge")).isPresent();
        assertThatThrownBy(() -> RampCommands.cancel(rig.h.queues, QueueHarness.room("attic"), null))
            .isInstanceOf(CommandRejectedException.class);
        assertThatThrownBy(() -> RampCommands.ramp(rig.h.queues, QueueHarness.room("attic")))
            .isInstanceOf(CommandRejectedException.class);
        assertThat(RampCommands.ramp(rig.h.queues, lounge)).isPresent();
    }

    @Test
    void deletingWorksWhileTheDeviceIsOfflineAndTheQueueIsFull() {
        installGliding();
        for (int i = 0; i < QueuePlanner.MAX_QUEUED; i++) {
            rig.h.enqueue("lounge", FakeCommandSpec.named("fill" + i).family("volume").build());
        }
        rig.h.offline.add(lounge);

        assertThat(RampCommands.cancel(rig.h.queues, lounge, "dusk"))
            .isInstanceOf(RampCommands.Cancellation.Cancelled.class);
    }

    @Test
    void aRampPastItsCommitPointCanNoLongerBeDeletedAndEndsSucceeded() {
        CommandId id = installGliding();
        rig.pacer.next = view -> Optional.empty();
        AtomicBoolean first = new AtomicBoolean();
        AtomicBoolean second = new AtomicBoolean(true);
        AtomicReference<RampCommands.Cancellation> answer = new AtomicReference<>();
        AtomicBoolean cancellable = new AtomicBoolean(true);
        rig.pointBehaviour = point -> {
            first.set(rig.h.queues.ledger().commitPausing(lounge, point.rampId()));
            second.set(rig.h.queues.ledger().commitPausing(lounge, point.rampId()));
            answer.set(RampCommands.cancel(rig.h.queues, lounge, null));
            cancellable.set(rig.ramp("lounge").orElseThrow().cancellable());
            return rig.landed(point);
        };

        rig.advance(Duration.ofSeconds(61));
        rig.h.runNext("lounge");

        assertThat(first).isTrue();
        assertThat(second).as("only once").isFalse();
        assertThat(answer.get()).isEqualTo(new RampCommands.Cancellation.Ending(id));
        assertThat(cancellable).isFalse();

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Succeeded(false, null));
    }

    @Test
    void aCommandOfTheFamilyDoesNotCancelARampThatIsPastItsCommitPoint() {
        CommandId id = installGliding();
        rig.pacer.next = view -> Optional.empty();
        AtomicBoolean installedDuring = new AtomicBoolean();
        rig.pointBehaviour = point -> {
            rig.h.queues.ledger().commitPausing(lounge, point.rampId());
            rig.h.enqueue("lounge", FakeCommandSpec.named("nudge").family(RampRig.LIGHTING).build());
            installedDuring.set(rig.ramp("lounge").isPresent());
            return rig.landed(point);
        };

        rig.advance(Duration.ofSeconds(61));
        rig.h.runNext("lounge");

        assertThat(installedDuring).as("still installed").isTrue();

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Succeeded(false, null));
    }

    @Test
    void aPointOfAnEndedRampIsDroppedWithoutRunning() {
        installGliding();
        rig.runner.wake();
        int before = rig.points.size();
        RampCommands.cancel(rig.h.queues, lounge, null);

        rig.h.runNext("lounge");

        assertThat(rig.points).hasSize(before);
        assertThat(rig.h.queues.queueFor(lounge).orElseThrow().headWaitingSince()).isEmpty();
    }

    @Test
    void aPointThatIsRunningWhenTheRampIsCancelledIsFencedAndTheCancelWaitsForIt() {
        installGliding();
        AtomicBoolean fencedWhileRunning = new AtomicBoolean();
        AtomicBoolean cancelDoneWhileRunning = new AtomicBoolean(true);
        rig.pointBehaviour = point -> {
            CompletableFuture<Void> done =
                rig.h.queues.ledger().cancelRamp(lounge, CancelReason.PAUSED, null, OptionalLong.empty());
            fencedWhileRunning.set(point.fenced());
            cancelDoneWhileRunning.set(done.isDone());
            return new Outcome.Succeeded(false, null);
        };

        rig.tick("lounge");

        assertThat(fencedWhileRunning).isTrue();
        assertThat(cancelDoneWhileRunning).as("the cancel waits for the point").isFalse();
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.h.queues.ledger().cancelRamp(lounge, CancelReason.PAUSED, null, OptionalLong.empty())).isDone();
    }

    @Test
    void rampsOfSeveralKeysCancelTogetherWithoutAKey() {
        CommandId first = rig.h.enqueue("lounge", rig.spec("a", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        CommandId second = rig.h.enqueue("lounge", new RampSpec("b", "b-body",
            RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), false, Set.of(), List.of()));

        RampCommands.Cancellation result = RampCommands.cancel(rig.h.queues, lounge, null);

        assertThat(result).isInstanceOfSatisfying(RampCommands.Cancellation.Cancelled.class, cancelled ->
            assertThat(cancelled.status().commandId()).isEqualTo(second));
        rig.h.runNext("lounge");
        rig.h.runNext("lounge");
        assertThat(rig.h.outcome(first)).isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
        assertThat(rig.h.outcome(second)).isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
    }

    @Test
    void deletingBetweenAGlidingPointsSendAndItsResultStillHoldsTheDevice() {
        installGliding();
        AtomicBoolean deleted = new AtomicBoolean();
        rig.pointBehaviour = point -> {
            if (point.kind() == RampPoint.Kind.STEP && !deleted.getAndSet(true)) {
                // The point is on its way to the device and has not reported: its transition is not known yet.
                RampCommands.cancel(rig.h.queues, lounge, "dusk");
            }
            return new Outcome.Succeeded(false, null);
        };

        rig.tick("lounge");

        assertThat(deleted).isTrue();
        assertThat(rig.points).extracting(RampPoint::kind).containsExactly(RampPoint.Kind.STEP, RampPoint.Kind.HOLD);
    }
}
