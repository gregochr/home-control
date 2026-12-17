package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A swept ramp command leaves no pending entry, and no mark outlives a nudge that settled before its ramp showed. */
class RampLateMarksTest {

    private RampRig rig;
    private ResourceId lounge;
    private ResourceId kitchen;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen");
        lounge = QueueHarness.room("lounge");
        kitchen = QueueHarness.room("kitchen");
    }

    private RampSpec dusk() {
        return new RampSpec("dusk", "dusk-body", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), false,
            Set.of(kitchen), List.of());
    }

    private static FakeCommandSpec coverAll() {
        return FakeCommandSpec.named("replace").family(RampRig.LIGHTING).covers(earlier -> true).build();
    }

    @Test
    void aQueuedRampSweptBySupersessionLeavesNoPendingEntrySoAReSendIsAFreshCommand() {
        CommandId first = rig.h.enqueue("lounge", dusk());

        rig.h.enqueue("lounge", coverAll());
        CommandId again = rig.h.enqueue("lounge", dusk());

        assertThat(rig.h.outcome(first)).isInstanceOf(Outcome.Superseded.class);
        assertThat(again).as("not the superseded command's id").isNotEqualTo(first);
    }

    @Test
    void aQueuedRampCancelledBeforeTheSweepKeepsItsCancelOutcome() {
        CommandId first = rig.h.enqueue("lounge", dusk());
        rig.h.queues.ledger().cancelRamp(lounge, CancelReason.DELETED, null, OptionalLong.empty());

        rig.h.enqueue("lounge", coverAll());

        assertThat(rig.h.outcome(first)).isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
        assertThat(rig.h.enqueue("lounge", dusk())).isNotEqualTo(first);
    }

    @Test
    void aQueuedRampSweptByTheLedgerLeavesNoPendingEntrySoAReSendIsAFreshCommand() {
        CommandId first = rig.h.enqueue("lounge", dusk());
        CommandId newer = rig.h.enqueue("lounge", FakeCommandSpec.named("later").family(RampRig.LIGHTING)
            .onRamp(family -> RampEffect.NONE).build());

        Sweep sweep = rig.h.queues.ledger().supersedeQueued(lounge, new CommandFamily(RampRig.LIGHTING), newer);
        CommandId again = rig.h.enqueue("lounge", dusk());

        assertThat(sweep.superseded()).isEqualTo(1);
        assertThat(rig.h.outcome(first)).isEqualTo(new Outcome.Superseded(newer));
        assertThat(again).as("not the superseded command's id").isNotEqualTo(first);
    }

    @Test
    void aQueuedRampCancelledBeforeTheLedgerSweepKeepsItsCancelOutcome() {
        CommandId first = rig.h.enqueue("lounge", dusk());
        CommandId newer = rig.h.enqueue("lounge", FakeCommandSpec.named("later").family(RampRig.LIGHTING)
            .onRamp(family -> RampEffect.NONE).build());
        rig.h.queues.ledger().cancelRamp(lounge, CancelReason.DELETED, null, OptionalLong.empty());

        rig.h.queues.ledger().supersedeQueued(lounge, new CommandFamily(RampRig.LIGHTING), newer);

        assertThat(rig.h.outcome(first)).isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
        assertThat(rig.h.enqueue("lounge", dusk())).isNotEqualTo(first);
    }

    @Test
    void aNudgeThatSettlesBetweenTheMemberReadAndTheRampShowingGivesItsMarkBack() {
        AtomicBoolean fired = new AtomicBoolean();
        rig.other = (command, context) -> new Outcome.Succeeded(false, 140);
        rig.h.enqueue("lounge", dusk());
        CommandId nudge = rig.h.enqueue("kitchen", FakeCommandSpec.named("bump").family(RampRig.LIGHTING)
            .onRamp(family -> {
                if (!fired.getAndSet(true)) {
                    // The installer has read the member's pending nudges and is asking about this one: it lands now,
                    // before the ramp is published, so no ramp is there to follow it up.
                    rig.h.runNext("kitchen");
                }
                return new RampEffect.Rebase(applied -> (Integer) applied);
            }).build());

        rig.h.runNext("lounge");

        assertThat(fired).isTrue();
        assertThat(rig.h.outcome(nudge)).isInstanceOf(Outcome.Succeeded.class);
        assertThat(rig.ramp("lounge").orElseThrow().marks()).isEmpty();
    }

    @Test
    void aNudgeStillQueuedWhenTheRampShowsKeepsItsMarkUntilItLands() {
        rig.other = (command, context) -> new Outcome.Succeeded(false, 140);
        rig.h.enqueue("lounge", dusk());
        CommandId nudge = rig.h.enqueue("kitchen", FakeCommandSpec.named("bump").family(RampRig.LIGHTING)
            .onRamp(family -> new RampEffect.Rebase(applied -> (Integer) applied)).build());

        rig.h.runNext("lounge");
        assertThat(rig.ramp("lounge").orElseThrow().marks()).containsOnlyKeys(nudge);
        rig.h.runNext("kitchen");

        assertThat(rig.ramp("lounge").orElseThrow().marks()).isEmpty();
    }

    @Test
    void theAppliedSequenceTracksTheNewestSuccessAndAFailureLeavesItAlone() {
        CommandId first = rig.h.enqueue("kitchen", FakeCommandSpec.named("a").family(RampRig.LIGHTING).build());
        rig.h.runNext("kitchen");
        long afterFirst = rig.h.queues.ledger().appliedSequence(kitchen);
        assertThat(afterFirst).isEqualTo(rig.h.queues.sequenceOf(first).orElse(afterFirst)).isPositive();

        rig.other = (command, context) -> new Outcome.Failed(Problems.internal());
        rig.h.enqueue("kitchen", FakeCommandSpec.named("b").family(RampRig.LIGHTING).build());
        rig.h.runNext("kitchen");

        assertThat(rig.h.queues.ledger().appliedSequence(kitchen)).isEqualTo(afterFirst);
    }

    @Test
    void aWriteRecordedOnAnotherResourceRaisesThatResourcesAppliedSequence() {
        CommandId writer = rig.h.enqueue("lounge", FakeCommandSpec.named("group").family(RampRig.LIGHTING).build());
        long before = rig.h.queues.ledger().appliedSequence(kitchen);

        rig.h.queues.ledger().recordApplied(kitchen, CommandFamily.of(RampRig.LIGHTING), writer);

        assertThat(before).isZero();
        assertThat(rig.h.queues.ledger().appliedSequence(kitchen))
            .isEqualTo(rig.h.queues.sequenceOf(writer).orElseThrow()).isPositive();
    }

    @Test
    void aNudgeAcceptedAndSettledEntirelyBetweenTheMemberReadAndTheRampShowingStillMovesTheRamp() {
        assertTheLateNudgeMovesTheRamp();
    }

    @Test
    void theSameHoldsForAStarterThatRecordedNoMemberSequences() {
        rig.rampExecutor = (command, context) -> {
            RampStart full = ((RampSpec) command.spec()).startedBy(context, false);
            return new Outcome.Ongoing(new RampStart(full.rampKey(), full.fingerprint(), full.plan(), full.startAt(),
                full.startTick(), full.beforeUnits(), full.thenOff(), full.onPending(), full.members(),
                full.overlaps()));
        };

        assertTheLateNudgeMovesTheRamp();
    }

    private void assertTheLateNudgeMovesTheRamp() {
        AtomicBoolean fired = new AtomicBoolean();
        rig.other = (command, context) ->
            new Outcome.Succeeded(false, command.spec().name().equals("late") ? 130 : 140);
        rig.h.enqueue("lounge", dusk());
        rig.h.enqueue("kitchen", FakeCommandSpec.named("bump").family(RampRig.LIGHTING)
            .onRamp(family -> {
                if (!fired.getAndSet(true)) {
                    // The installer has read what is pending on the member, so this one is not in what it read: it is
                    // accepted and settles before the ramp is published, when nothing can mark it or find it pending.
                    rig.h.enqueue("kitchen", FakeCommandSpec.named("late").family(RampRig.LIGHTING)
                        .onRamp(later -> new RampEffect.Rebase(applied -> (Integer) applied)).build());
                    rig.h.runNext("kitchen");
                    rig.h.runNext("kitchen");
                }
                return new RampEffect.Rebase(applied -> (Integer) applied);
            }).build());

        rig.h.runNext("lounge");

        assertThat(fired).isTrue();
        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(view.plan().fromUnits()).as("the later nudge's level").isEqualTo(130.0);
        assertThat(view.marks()).isEmpty();
    }
}
