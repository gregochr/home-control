package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What happens to a ramp when a nudge to its room or to one of its members finishes (R3, R4, R23). */
class RampNudgeTest {

    private RampRig rig;
    private ResourceId lounge;
    private ResourceId kitchen;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen");
        lounge = QueueHarness.room("lounge");
        kitchen = QueueHarness.room("kitchen");
    }

    private static FakeCommandSpec bump() {
        return FakeCommandSpec.named("bump").family(RampRig.LIGHTING)
            .onRamp(family -> new RampEffect.Rebase(applied -> (Integer) applied)).build();
    }

    private RampSpec wide(String key) {
        return new RampSpec(key, key + "-body", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), false,
            Set.of(kitchen), List.of());
    }

    @Test
    void aNudgeToTheRampsOwnRoomMovesTheRampToTheLevelItLeftAndIsNotAnOverride() {
        CommandId ramp = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        rig.other = (command, context) -> new Outcome.Succeeded(false, 150);

        CommandId bump = rig.h.enqueue("lounge", bump());
        assertThat(rig.ramp("lounge").orElseThrow().id()).as("accepting a nudge does not end the ramp").isEqualTo(ramp);
        rig.h.runNext("lounge");

        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(view.plan().fromUnits()).isEqualTo(150.0);
        assertThat(view.endAt()).isAfterOrEqualTo(view.startAt());
        assertThat(view.base(lounge)).isEqualTo(rig.h.queues.sequenceOf(bump).orElseThrow());
        assertThat(view.base(lounge)).isGreaterThan(view.sequence());
    }

    @Test
    void aFailedNudgeLeavesTheRampWhereItIs() {
        rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        rig.other = (command, context) -> new Outcome.Failed(Problems.internal());

        rig.h.enqueue("lounge", bump());
        rig.h.runNext("lounge");

        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(80 * 2.54);
    }

    @Test
    void aNudgeAcceptedBeforeARampThatIsStillPendingDoesNotMoveIt() {
        rig.other = (command, context) -> new Outcome.Succeeded(false, 150);
        rig.h.enqueue("lounge", bump());
        rig.h.enqueue("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));

        rig.h.runNext("lounge");
        rig.h.runNext("lounge");

        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).as("the ramp keeps its explicit from")
            .isEqualTo(80 * 2.54);
    }

    @Test
    void aNudgeToAMemberIsMarkedWhenTheWorkerTakesItAndMovesTheRampWhenItLands() {
        rig.install("lounge", wide("wide"));
        AtomicReference<Set<CommandId>> marksWhileRunning = new AtomicReference<>();
        rig.other = (command, context) -> {
            marksWhileRunning.set(rig.ramp("lounge").orElseThrow().marks().keySet());
            return new Outcome.Succeeded(false, 140);
        };

        CommandId nudge = rig.h.enqueue("kitchen", bump());
        assertThat(rig.ramp("lounge").orElseThrow().marks()).as("not marked at intake").isEmpty();
        rig.h.runNext("kitchen");

        assertThat(marksWhileRunning.get()).containsExactly(nudge);
        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(view.marks()).isEmpty();
        assertThat(view.plan().fromUnits()).isEqualTo(140.0);
        assertThat(view.base(kitchen)).isEqualTo(rig.h.queues.sequenceOf(nudge).orElseThrow());
        assertThat(view.base(kitchen)).isGreaterThan(view.sequence());
    }

    @Test
    void aNudgeToAMemberThatFailsClearsItsMarkAndLeavesTheRampAlone() {
        rig.install("lounge", wide("wide"));
        rig.other = (command, context) -> new Outcome.Failed(Problems.internal());

        rig.h.enqueue("kitchen", bump());
        rig.h.runNext("kitchen");

        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(view.marks()).isEmpty();
        assertThat(view.plan().fromUnits()).isEqualTo(80 * 2.54);
    }

    @Test
    void aMarkThatNeverFinishesExpiresWhenTheNextPointIsAccepted() {
        rig.install("lounge", wide("wide"));
        rig.pacer.next = view -> Optional.of(view.startTick());
        CommandId nudge = new CommandId(new java.util.UUID(6, 6));
        rig.h.queues.ledger().markRebase(lounge, rig.ramp("lounge").orElseThrow().id(), kitchen, nudge);
        assertThat(rig.ramp("lounge").orElseThrow().marks()).containsKey(nudge);
        rig.advance(Duration.ofMinutes(2));
        rig.h.runNext("lounge");

        rig.runner.wake();

        assertThat(rig.ramp("lounge").orElseThrow().marks()).isEmpty();
    }

    @Test
    void aMemberNudgeOfAnotherFamilyIsNotMarked() {
        rig.install("lounge", wide("wide"));
        AtomicReference<Set<CommandId>> marksWhileRunning = new AtomicReference<>();
        rig.other = (command, context) -> {
            marksWhileRunning.set(rig.ramp("lounge").orElseThrow().marks().keySet());
            return new Outcome.Succeeded(false, null);
        };

        rig.h.enqueue("kitchen", FakeCommandSpec.named("volume").family("volume").build());
        rig.h.runNext("kitchen");

        assertThat(marksWhileRunning.get()).isEmpty();
    }

    @Test
    void aMembersReportJudgedAsACancelEndsTheRampOnAnotherResource() {
        CommandId id = rig.install("lounge", wide("wide"));
        rig.pacer.next = view -> Optional.of(view.startTick());
        rig.tick("lounge");
        rig.watch.watched = new WatchResult.Cancel(CancelReason.EXTERNAL_CHANGE);

        rig.h.report("kitchen", Map.of("online", true));

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.EXTERNAL_CHANGE, null));
        assertThat(rig.ramp("lounge")).isEmpty();
    }

    @Test
    void aMembersReportJudgedAsARebaseMovesTheRampOnAnotherResource() {
        rig.install("lounge", wide("wide"));
        rig.pacer.next = view -> Optional.of(view.startTick());
        rig.tick("lounge");
        rig.watch.watched = new WatchResult.Rebase(120);

        rig.h.report("kitchen", Map.of("online", true));

        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(120.0);
        rig.watch.watched = WatchResult.OBSERVED;
        rig.h.report("kitchen", Map.of("online", true));
        assertThat(rig.ramp("lounge")).isPresent();
    }

    @Test
    void aReportOfAResourceNoRampCoversAsksNoWatch() {
        rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        rig.tick("lounge");

        rig.h.report("kitchen", Map.of("online", true));

        assertThat(rig.watch.reportsWatched).isEmpty();
    }

    @Test
    void cancellingRampsIsIdempotentAndRespectsTheAgeLimit() {
        CommandId id = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        CommandLedger ledger = rig.h.queues.ledger();

        ledger.cancelRamp(lounge, CancelReason.REPLACED, null, OptionalLong.of(1));
        assertThat(rig.ramp("lounge")).as("a ramp not older than the limit stays").isPresent();

        ledger.cancelRamp(lounge, CancelReason.PAUSED, null, OptionalLong.empty());
        ledger.cancelRamp(lounge, CancelReason.REPLACED, null, OptionalLong.empty());

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.PAUSED, null));
        assertThat(rig.ramp("lounge")).isEmpty();
    }

    @Test
    void aRebaseOrClearOfARampThatIsGoneIsIgnored() {
        CommandLedger ledger = rig.h.queues.ledger();
        CommandId nudge = new CommandId(new java.util.UUID(5, 5));

        ledger.markRebase(lounge, nudge, kitchen, nudge);
        rig.h.queues.rampLink().rebaseRamp(lounge, nudge, kitchen, 100, nudge, 1L);
        ledger.clearRebase(lounge, nudge, nudge);
        rig.h.queues.rampLink().rebaseRamp(lounge, nudge, kitchen, 100, null, 2L);

        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(ledger.commitPausing(lounge, nudge)).isFalse();
    }
}
