package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The edges of the ramp lane, what it does after a nudge, the queue lock helpers and the ramp link. */
class RampLaneBranchesTest {

    private RampRig rig;
    private ResourceId lounge;
    private ResourceId kitchen;
    private ResourceQueue queue;
    private CommandId ramp;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen");
        lounge = QueueHarness.room("lounge");
        kitchen = QueueHarness.room("kitchen");
        queue = rig.h.queues.requireQueue(lounge);
    }

    private void installDusk() {
        ramp = rig.install("lounge", new RampSpec("dusk", "dusk-body", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000),
            false, Set.of(kitchen), List.of()));
    }

    private <T> T locked(ResourceQueue target, Supplier<T> change) {
        return target.underLock(change);
    }

    private QueuedCommand pointFor(RampPoint spec, long sequence) {
        return new QueuedCommand(spec, new CommandId(new UUID(9, sequence)), lounge, now(), "ramp",
            sequence, 0);
    }

    private java.time.Instant now() {
        return rig.h.deps.clock().instant();
    }

    private static FakeCommandSpec bump() {
        return FakeCommandSpec.named("bump").family(RampRig.LIGHTING)
            .onRamp(family -> new RampEffect.Rebase(applied -> (Integer) applied)).build();
    }

    private static FakeCommandSpec plain() {
        return FakeCommandSpec.named("plain").family(RampRig.LIGHTING).build();
    }

    private QueuedCommand command(CommandSpec spec, long sequence) {
        return new QueuedCommand(spec, new CommandId(new UUID(4, sequence)), lounge, now(), "deck",
            sequence, 0);
    }

    @Test
    void aPointIsDroppedWhenFencedOrWhenItsRampIsGoneAndAHoldNeverIsForThat() {
        installDusk();
        RampPoint fenced = RampPoint.of(ramp, 0, RampPoint.Kind.STEP);
        fenced.fence();
        RampPoint other = RampPoint.of(new CommandId(new UUID(5, 5)), 0, RampPoint.Kind.STEP);
        RampPoint mine = RampPoint.of(ramp, 0, RampPoint.Kind.STEP);
        RampPoint hold = RampPoint.hold(new CommandId(new UUID(5, 5)), 0,
            new RampPoint.Hold(10, null, new CommandFamily(RampRig.LIGHTING)));

        assertThat(locked(queue, () -> queue.lane().dropsBeforeStart(pointFor(fenced, 1)))).isTrue();
        assertThat(locked(queue, () -> queue.lane().dropsBeforeStart(pointFor(other, 2)))).isTrue();
        assertThat(locked(queue, () -> queue.lane().dropsBeforeStart(pointFor(mine, 3)))).isFalse();
        assertThat(locked(queue, () -> queue.lane().dropsBeforeStart(pointFor(hold, 4)))).isFalse();
    }

    @Test
    void aStepOfARampThatIsNotInstalledIsDropped() {
        RampPoint step = RampPoint.of(new CommandId(new UUID(5, 5)), 0, RampPoint.Kind.STEP);

        assertThat(locked(queue, () -> queue.lane().dropsBeforeStart(pointFor(step, 1)))).isTrue();
    }

    @Test
    void aPointIsOnlyAcceptedForTheInstalledRampWithNoPointInFlightAndNoStepAfterTheEnd() {
        RampPoint lost = RampPoint.of(new CommandId(new UUID(5, 5)), 0, RampPoint.Kind.STEP);
        locked(queue, () -> {
            queue.lane().acceptPoint(lost);
            return Boolean.TRUE;
        });
        assertThat(queue.lane().noPoints()).as("no ramp installed").isTrue();

        installDusk();
        locked(queue, () -> {
            queue.lane().acceptPoint(lost);
            return Boolean.TRUE;
        });
        assertThat(queue.lane().noPoints()).as("another ramp's point").isTrue();

        RampPoint step = RampPoint.of(ramp, 0, RampPoint.Kind.STEP);
        locked(queue, () -> {
            queue.lane().acceptPoint(step);
            queue.lane().acceptPoint(RampPoint.of(ramp, 0, RampPoint.Kind.STEP));
            return Boolean.TRUE;
        });
        assertThat(queue.lane().points()).as("a second point waits for the first").hasSize(1);
        rig.h.runNext("lounge");

        locked(queue, () -> {
            queue.lane().active().endTaken();
            queue.lane().acceptPoint(RampPoint.of(ramp, 0, RampPoint.Kind.STEP));
            return Boolean.TRUE;
        });
        assertThat(queue.lane().noPoints()).as("no step after the end is taken").isTrue();
        locked(queue, () -> {
            queue.lane().acceptPoint(RampPoint.of(ramp, 0, RampPoint.Kind.END));
            return Boolean.TRUE;
        });
        assertThat(queue.lane().points()).as("the end itself").hasSize(1);
    }

    @Test
    void theEndOfARampIsRefusedOnceItIsPastItsCommitPointAndOtherwiseCancelsIt() {
        installDusk();
        assertThat(locked(queue, () -> queue.lane().commitPausing(new CommandId(new UUID(5, 5))))).isFalse();
        assertThat(locked(queue, () -> queue.lane().commitPausing(ramp))).as("not at its end").isFalse();
        locked(queue, () -> {
            queue.lane().active().endTaken();
            return Boolean.TRUE;
        });
        assertThat(locked(queue, () -> queue.lane().commitPausing(ramp))).isTrue();

        locked(queue, () -> {
            queue.lane().end(CancelReason.DELETED, null);
            return Boolean.TRUE;
        });
        assertThat(rig.ramp("lounge")).as("past the commit point nothing ends it").isPresent();
        assertThat(locked(rig.h.queues.requireQueue(kitchen), () -> {
            rig.h.queues.requireQueue(kitchen).lane().end(CancelReason.DELETED, null);
            return rig.h.queues.requireQueue(kitchen).lane().active();
        })).as("no ramp, nothing to end").isNull();
        assertThat(locked(rig.h.queues.requireQueue(kitchen),
            () -> rig.h.queues.requireQueue(kitchen).lane().commitPausing(ramp))).isFalse();
    }

    @Test
    void aCancelOnlyEndsARampAcceptedBeforeTheLimitAndSupersedesQueuedHolds() {
        installDusk();
        RampPoint hold = RampPoint.hold(ramp, 0, new RampPoint.Hold(10, null, new CommandFamily(RampRig.LIGHTING)));
        locked(queue, () -> {
            queue.lane().acceptPoint(hold);
            return Boolean.TRUE;
        });

        locked(queue, () -> queue.lane().cancel(CancelReason.REPLACED, null, OptionalLong.empty(),
            OptionalLong.of(0)));
        assertThat(rig.ramp("lounge")).as("accepted at or after the limit").isPresent();
        assertThat(queue.lane().noPoints()).as("a hold accepted at or after the limit is not superseded").isFalse();

        locked(queue, () -> queue.lane().cancel(CancelReason.REPLACED, null, OptionalLong.empty(),
            OptionalLong.empty()));
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(queue.lane().noPoints()).as("a cancel with no limit supersedes it").isTrue();
    }

    @Test
    void aNudgeThatFinishesAfterTheEndIsTakenRaisesTheBaseButDoesNotMoveTheRamp() {
        installDusk();
        locked(queue, () -> {
            queue.lane().active().endTaken();
            queue.lane().reactions().afterSettled(command(bump(), 50), new Outcome.Succeeded(false, 30));
            return Boolean.TRUE;
        });

        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(view.plan().fromUnits()).isEqualTo(80 * 2.54);
        assertThat(view.base(lounge)).isEqualTo(50);
    }

    @Test
    void aNudgeThatDoesNotRebaseLeavesTheInstalledAndThePendingRampsAlone() {
        installDusk();
        rig.h.enqueue("kitchen", rig.spec("later", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        ResourceQueue kitchenQueue = rig.h.queues.requireQueue(kitchen);
        locked(queue, () -> {
            queue.lane().reactions().afterSettled(command(plain(), 51), new Outcome.Succeeded(false, 30));
            return Boolean.TRUE;
        });
        locked(kitchenQueue, () -> {
            kitchenQueue.lane().reactions().afterSettled(command(plain(), 52), new Outcome.Succeeded(false, 30));
            return Boolean.TRUE;
        });

        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(80 * 2.54);
        rig.h.runNext("kitchen");
        assertThat(rig.ramp("kitchen").orElseThrow().plan().fromUnits()).isEqualTo(80 * 2.54);
    }

    @Test
    void aNudgeWithNoRampAnywhereIsIgnored() {
        locked(queue, () -> {
            queue.lane().reactions().afterSettled(command(bump(), 53), new Outcome.Succeeded(false, 30));
            return Boolean.TRUE;
        });

        assertThat(rig.ramp("lounge")).isEmpty();
    }

    @Test
    void aMemberNudgeThatDidNotApplyClearsItsMarkInsteadOfRebasing() {
        installDusk();
        ResourceQueue kitchenQueue = rig.h.queues.requireQueue(kitchen);
        List<Outcome.Executed> results = List.of(new Outcome.Failed(Problems.internal()),
            new Outcome.Succeeded(false, null), new Outcome.Succeeded(false, 30));
        List<CommandSpec> specs = List.of(bump(), bump(), plain());
        for (int i = 0; i < results.size(); i++) {
            QueuedCommand nudge = command(specs.get(i), 60 + i);
            rig.h.queues.ledger().markRebase(lounge, ramp, kitchen, nudge.id());
            assertThat(rig.ramp("lounge").orElseThrow().marks()).containsKey(nudge.id());
            Outcome.Executed result = results.get(i);
            locked(kitchenQueue, () -> {
                kitchenQueue.lane().reactions().afterSettled(nudge, result);
                return Boolean.TRUE;
            });
            assertThat(rig.ramp("lounge").orElseThrow().marks()).as("case %d", i).doesNotContainKey(nudge.id());
            assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(80 * 2.54);
        }
    }

    @Test
    void aMemberNudgeThatAppliedRebasesTheRampAndAnEndingRampIsOnlyUnmarked() {
        installDusk();
        ResourceQueue kitchenQueue = rig.h.queues.requireQueue(kitchen);
        QueuedCommand nudge = command(bump(), 70);
        rig.h.queues.ledger().markRebase(lounge, ramp, kitchen, nudge.id());
        locked(kitchenQueue, () -> {
            kitchenQueue.lane().reactions().afterSettled(nudge, new Outcome.Succeeded(false, 150));
            return Boolean.TRUE;
        });
        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(150.0);

        locked(queue, () -> {
            queue.lane().active().endTaken();
            return Boolean.TRUE;
        });
        rig.h.queues.rampLink().rebaseRamp(lounge, ramp, kitchen, 99, null,
            rig.h.queues.rampLink().nextSettleStamp());
        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).as("an ending ramp keeps its plan")
            .isEqualTo(150.0);
    }

    @Test
    void aRebaseOfAResourceWithNoRampDoesNothing() {
        rig.h.queues.rampLink().rebaseRamp(lounge, new CommandId(new UUID(8, 7)), kitchen, 5,
            new CommandId(new UUID(8, 8)), 1L);
        rig.h.queues.ledger().clearRebase(lounge, ramp, new CommandId(new UUID(8, 8)));
        rig.h.queues.ledger().markRebase(lounge, ramp, kitchen, new CommandId(new UUID(8, 8)));

        assertThat(rig.ramp("lounge")).isEmpty();
    }
}
