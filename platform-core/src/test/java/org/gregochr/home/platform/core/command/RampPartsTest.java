package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.Test;

/** The pending ramp commands, the points and the queue view of a ramp, each on its own. */
class RampPartsTest {

    private static final Instant T0 = Instant.parse("2026-12-15T20:00:00Z");
    private static final ResourceId LOUNGE = QueueHarness.room("lounge");

    private static QueuedCommand ramp(String key, String body, long sequence) {
        RampSpec spec = new RampSpec(key, body, RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), false, Set.of(),
            List.of());
        return new QueuedCommand(spec, new CommandId(new UUID(0, sequence)), LOUNGE, T0, "deck", sequence, 0);
    }

    private static QueuedCommand point(RampPoint.Kind kind, CommandId ramp, long sequence) {
        RampPoint spec = kind == RampPoint.Kind.HOLD
            ? RampPoint.hold(ramp, 0, new RampPoint.Hold(50, null, new CommandFamily(RampRig.LIGHTING)))
            : RampPoint.of(ramp, 0, kind);
        return new QueuedCommand(spec, new CommandId(new UUID(9, sequence)), LOUNGE, T0, "ramp", sequence, 0);
    }

    @Test
    void aPendingRampIsMatchedByKeyAndBodyUnlessItWasCancelled() {
        RampPending pending = new RampPending();
        QueuedCommand dusk = ramp("dusk", "a", 1);
        pending.add(dusk);

        assertThat(pending.matching((RampCommand) dusk.spec())).contains(dusk.id());
        assertThat(pending.matching((RampCommand) ramp("dusk", "b", 2).spec())).as("another body").isEmpty();
        assertThat(pending.matching((RampCommand) ramp("dawn", "a", 3).spec())).as("another key").isEmpty();
        pending.cancel(CancelReason.DELETED, null, OptionalLong.empty(), OptionalLong.empty());
        assertThat(pending.matching((RampCommand) dusk.spec())).as("cancelled").isEmpty();
    }

    @Test
    void aPendingRampIsCancelledOnceWithinTheLimits() {
        RampPending pending = new RampPending();
        pending.add(ramp("one", "a", 1));
        pending.add(ramp("two", "a", 5));

        assertThat(pending.cancel(CancelReason.REPLACED, new CommandId(new UUID(7, 7)), OptionalLong.of(3),
            OptionalLong.empty())).hasSize(1);
        assertThat(pending.cancel(CancelReason.DELETED, null, OptionalLong.empty(), OptionalLong.of(3)))
            .as("the first is cancelled already, the second is too new").isEmpty();
        assertThat(pending.cancel(CancelReason.DELETED, null, OptionalLong.empty(), OptionalLong.empty()))
            .as("the second, now").hasSize(1);
        assertThat(pending.all().getFirst().outcome().reason()).as("the first reason stands")
            .isEqualTo(CancelReason.REPLACED);
        assertThat(pending.all().getFirst().outcome().by()).isEqualTo(new CommandId(new UUID(7, 7)));
        pending.all().getFirst().cancel(CancelReason.DELETED, null);
        assertThat(pending.all().getFirst().outcome().reason()).isEqualTo(CancelReason.REPLACED);
    }

    @Test
    void aPendingRampIsCancelledByKeyOrAllOfThem() {
        RampPending pending = new RampPending();
        pending.add(ramp("one", "a", 1));
        pending.add(ramp("two", "a", 2));

        assertThat(pending.cancelKey("two", CancelReason.DELETED)).hasSize(1);
        assertThat(pending.cancelKey("two", CancelReason.DELETED)).as("only once").isEmpty();
        assertThat(pending.cancelKey(null, CancelReason.DELETED)).as("the rest").hasSize(1);
    }

    @Test
    void aKeyDoesNotCancelACommandThatIsNotARamp() {
        RampPending pending = new RampPending();
        pending.add(new QueuedCommand(FakeCommandSpec.named("volume").family("volume").build(),
            new CommandId(new UUID(0, 4)), LOUNGE, T0, "deck", 4, 0));

        assertThat(pending.cancelKey("volume", CancelReason.DELETED)).isEmpty();
    }

    @Test
    void aCommandThatOverridesCancelsThePendingRampsOfItsFamily() {
        RampPending pending = new RampPending();
        pending.add(ramp("one", "a", 1));
        QueuedCommand overriding = new QueuedCommand(FakeCommandSpec.named("set").family(RampRig.LIGHTING)
            .onRamp(family -> new RampEffect.Cancel(CancelReason.OVERRIDDEN)).build(), new CommandId(new UUID(0, 8)),
            LOUNGE, T0, "deck", 8, 0);

        pending.cancelOverridden(overriding);

        assertThat(pending.all().getFirst().outcome().reason()).isEqualTo(CancelReason.OVERRIDDEN);
        assertThat(pending.all().getFirst().outcome().by()).isEqualTo(overriding.id());
    }

    @Test
    void droppingARampFencesItsPointsAndSparesHoldsAndOtherRamps() {
        RampPoints points = new RampPoints();
        CommandId mine = new CommandId(new UUID(1, 1));
        CommandId other = new CommandId(new UUID(2, 2));
        QueuedCommand step = point(RampPoint.Kind.STEP, mine, 1);
        QueuedCommand hold = point(RampPoint.Kind.HOLD, mine, 2);
        QueuedCommand foreign = point(RampPoint.Kind.STEP, other, 3);
        points.add(step);
        points.add(hold);
        points.add(foreign);

        points.dropRamp(mine);

        assertThat(points.snapshot()).containsExactly(hold, foreign);
        assertThat(((RampPoint) step.spec()).fenced()).isTrue();
    }

    @Test
    void aRunningPointIsFencedWhenItsRampIsDroppedButNotAHoldNorAnotherRamp() {
        CommandId mine = new CommandId(new UUID(1, 1));
        RampPoints running = new RampPoints();
        RampPoint step = (RampPoint) point(RampPoint.Kind.STEP, mine, 1).spec();
        running.begin(step, 1L);
        running.dropRamp(new CommandId(new UUID(5, 5)));
        assertThat(step.fenced()).as("another ramp").isFalse();
        running.dropRamp(mine);
        assertThat(step.fenced()).isTrue();

        RampPoints holding = new RampPoints();
        RampPoint hold = (RampPoint) point(RampPoint.Kind.HOLD, mine, 2).spec();
        holding.begin(hold, 2L);
        holding.dropRamp(mine);
        assertThat(hold.fenced()).as("a hold outlives its ramp").isFalse();
        assertThat(holding.end()).isSameAs(holding.done());
    }

    @Test
    void holdsAreSupersededWhenBeatenAndAllPointsClearedOnShutdown() {
        CommandId mine = new CommandId(new UUID(1, 1));
        RampPoints points = new RampPoints();
        RampPoint running = (RampPoint) point(RampPoint.Kind.HOLD, mine, 1).spec();
        points.begin(running, 1L);
        QueuedCommand queuedHold = point(RampPoint.Kind.HOLD, mine, 2);
        QueuedCommand step = point(RampPoint.Kind.STEP, mine, 3);
        points.add(queuedHold);
        points.add(step);

        points.supersedeHolds(hold -> false, OptionalLong.empty());
        assertThat(points.snapshot()).as("nothing beats them").hasSize(2);
        assertThat(running.fenced()).isFalse();
        points.supersedeHolds(hold -> true, OptionalLong.empty());
        assertThat(points.snapshot()).containsExactly(step);
        assertThat(running.fenced()).isTrue();

        points.clear();
        assertThat(points.isEmpty()).isTrue();
        assertThat(((RampPoint) step.spec()).fenced()).isTrue();
        new RampPoints().clear();
    }

    @Test
    void aSweepSupersedesOnlyTheHoldsAcceptedBeforeItsOwnSequence() {
        CommandId mine = new CommandId(new UUID(1, 1));
        RampPoints points = new RampPoints();
        RampPoint running = (RampPoint) point(RampPoint.Kind.HOLD, mine, 9).spec();
        points.begin(running, 9L);
        QueuedCommand older = point(RampPoint.Kind.HOLD, mine, 3);
        QueuedCommand newer = point(RampPoint.Kind.HOLD, mine, 8);
        points.add(older);
        points.add(newer);

        points.supersedeHolds(hold -> true, OptionalLong.of(5));

        assertThat(points.snapshot()).as("the hold a newer command accepted stays").containsExactly(newer);
        assertThat(((RampPoint) older.spec()).fenced()).isTrue();
        assertThat(((RampPoint) newer.spec()).fenced()).isFalse();
        assertThat(running.fenced()).as("a running hold of a newer command is not fenced").isFalse();

        points.supersedeHolds(hold -> true, OptionalLong.of(10));
        assertThat(points.snapshot()).isEmpty();
        assertThat(running.fenced()).isTrue();
    }

    @Test
    void holdsAreBeatenByACommandOfTheirFamilyThatCancelsRamps() {
        RampPoints points = new RampPoints();
        QueuedCommand hold = point(RampPoint.Kind.HOLD, new CommandId(new UUID(1, 1)), 1);
        points.add(hold);

        points.supersedeHoldsOverriddenBy(FakeCommandSpec.named("volume").family("volume").build());
        assertThat(points.snapshot()).hasSize(1);
        points.supersedeHoldsOverriddenBy(FakeCommandSpec.named("set").family(RampRig.LIGHTING)
            .onRamp(family -> new RampEffect.Cancel(CancelReason.OVERRIDDEN)).build());
        assertThat(points.snapshot()).isEmpty();
    }

    @Test
    void theQueueViewFindsTheRampByItsIdAndSequence() {
        RampRig rig = new RampRig("lounge");
        CommandId id = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        RampView view = rig.ramp("lounge").orElseThrow();
        QueueView queue = new QueueView(null, List.of(), List.of(), view);

        assertThat(queue.status(id)).isPresent();
        assertThat(queue.sequenceOf(id)).isPresent();
        assertThat(queue.status(new CommandId(new UUID(3, 3)))).isEmpty();
        assertThat(queue.sequenceOf(new CommandId(new UUID(3, 3)))).isEmpty();
        assertThat(new QueueView(null, List.of(), List.of(), null).status(id)).isEmpty();
        assertThat(new QueueView(null, List.of(), List.of(), null).sequenceOf(id)).isEmpty();
    }

    @Test
    void theUnavailableLedgerRefusesEveryRampCall() {
        CommandLedger none = CommandLedger.unavailable();
        CommandId id = new CommandId(new UUID(1, 1));

        assertThatThrownBy(() -> none.cancelRamp(LOUNGE, CancelReason.DELETED, id, OptionalLong.empty()))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> none.cancelInstalledRamp(LOUNGE, id, CancelReason.DELETED, null,
            OptionalLong.empty()))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> none.markRebase(LOUNGE, id, LOUNGE, id)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> none.appliedSequence(LOUNGE)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> none.clearRebase(LOUNGE, id, id)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> none.ramp(LOUNGE)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> none.commitPausing(LOUNGE, id)).isInstanceOf(IllegalStateException.class);
    }
}
