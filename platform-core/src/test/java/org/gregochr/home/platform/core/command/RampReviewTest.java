package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The fixes of the third review of the runner: the commit point, marks, members' bases and pending ramps. */
class RampReviewTest {

    private static final Problem TIMEOUT = new Problem(ProblemType.DEVICE_TIMEOUT, "Timeout", "no answer",
        java.util.Map.of());

    private RampRig rig;
    private ResourceId lounge;
    private ResourceId kitchen;
    private ResourceId bedroom;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen", "bedroom");
        lounge = QueueHarness.room("lounge");
        kitchen = QueueHarness.room("kitchen");
        bedroom = QueueHarness.room("bedroom");
    }

    private RampSpec dusk(String key, Set<ResourceId> members) {
        return new RampSpec(key, key + "-body", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), false, members,
            List.of());
    }

    private static FakeCommandSpec bump(java.util.function.ToIntFunction<Object> units) {
        return FakeCommandSpec.named("bump").family(RampRig.LIGHTING)
            .onRamp(family -> new RampEffect.Rebase(units::applyAsInt)).build();
    }

    private static FakeCommandSpec bump() {
        return bump(applied -> (Integer) applied);
    }

    /** A ramp whose end has been taken once, whose pause failed, and which is therefore past its commit point. */
    private CommandId pausingAfterAFailedPause() {
        CommandId id = rig.install("lounge", dusk("dusk", Set.of(kitchen)));
        rig.pointBehaviour = point -> {
            rig.h.queues.ledger().commitPausing(lounge, point.rampId());
            return new Outcome.Failed(TIMEOUT);
        };
        rig.advance(Duration.ofSeconds(61));
        rig.tick("lounge");
        return id;
    }

    @Test
    void aRetriedEndKeepsAPausingRampCommittedSoDeleteAnswersEndingAndNoNudgeMovesIt() {
        CommandId id = pausingAfterAFailedPause();
        assertThat(rig.ramp("lounge").orElseThrow().phase()).as("after the failed pause")
            .isEqualTo(RampView.Phase.PAUSING);
        AtomicReference<RampView.Phase> phase = new AtomicReference<>();
        AtomicReference<RampCommands.Cancellation> answer = new AtomicReference<>();
        AtomicBoolean commitAgain = new AtomicBoolean(true);
        rig.pointBehaviour = point -> {
            phase.set(rig.ramp("lounge").orElseThrow().phase());
            answer.set(RampCommands.cancel(rig.h.queues, lounge, null));
            commitAgain.set(rig.h.queues.ledger().commitPausing(lounge, point.rampId()));
            return new Outcome.Failed(TIMEOUT);
        };

        rig.advance(Duration.ofMillis(300));
        rig.tick("lounge");

        assertThat(phase).as("the retried end").hasValue(RampView.Phase.PAUSING);
        assertThat(answer.get()).isEqualTo(new RampCommands.Cancellation.Ending(id));
        assertThat(commitAgain).as("already committed").isFalse();
        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).as("no nudge moved it")
            .isEqualTo(80 * 2.54);
    }

    @Test
    void aFailingRetryOfThePauseEndsTheRampAsItsPauseNotItsEnd() {
        CommandId id = pausingAfterAFailedPause();

        rig.advance(Duration.ofSeconds(61));
        rig.tick("lounge");
        rig.runner.wake();

        assertThat(rig.h.outcome(id)).isInstanceOfSatisfying(Outcome.Failed.class, failed ->
            assertThat(failed.problem().extensions()).containsEntry(Problems.FAILED_STEP, "ramp/pause"));
    }

    @Test
    void aNudgeDuringTheRetryOfAPauseDoesNotRebaseTheRamp() {
        pausingAfterAFailedPause();
        rig.other = (command, context) -> new Outcome.Succeeded(false, 140);

        rig.h.enqueue("kitchen", bump());
        rig.h.runNext("kitchen");

        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(80 * 2.54);
        assertThat(rig.ramp("lounge").orElseThrow().phase()).isEqualTo(RampView.Phase.PAUSING);
    }

    @Test
    void aNudgeThatAppliedBetweenTheStarterReadingAndTheInstallLeavesTheBaseAtWhatTheStarterSaw() {
        CommandId ramp = rig.h.enqueue("lounge", dusk("dusk", Set.of(kitchen)));
        AtomicReference<CommandId> nudge = new AtomicReference<>();
        rig.rampExecutor = (command, context) -> {
            RampStart start = ((RampSpec) command.spec()).startedBy(context, false);
            nudge.set(rig.h.enqueue("kitchen", bump()));
            rig.h.runNext("kitchen");
            return new Outcome.Ongoing(start);
        };

        rig.h.runNext("lounge");

        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(view.id()).isEqualTo(ramp);
        assertThat(view.base(kitchen)).as("the ramp has not seen that write").isEqualTo(view.sequence());
        assertThat(view.base(kitchen)).isLessThan(rig.h.queues.sequenceOf(nudge.get()).orElseThrow());
        assertThat(rig.h.queues.ledger().appliedSequence(kitchen)).as("so a point finds a newer write")
            .isGreaterThan(view.base(kitchen));
        assertThat(view.marks()).isEmpty();
    }

    @Test
    void aNudgeStillQueuedAtInstallIsMarkedAndItsLandingRebasesTheRamp() {
        rig.h.enqueue("lounge", dusk("dusk", Set.of(kitchen)));
        rig.rampExecutor = (command, context) -> {
            RampStart start = ((RampSpec) command.spec()).startedBy(context, false);
            return new Outcome.Ongoing(start);
        };
        CommandId nudge = rig.h.enqueue("kitchen", bump());
        rig.other = (command, context) -> new Outcome.Succeeded(false, 140);

        rig.h.runNext("lounge");
        assertThat(rig.ramp("lounge").orElseThrow().marks()).containsOnlyKeys(nudge);
        rig.h.runNext("kitchen");

        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(view.plan().fromUnits()).isEqualTo(140.0);
        assertThat(view.base(kitchen)).isEqualTo(rig.h.queues.sequenceOf(nudge).orElseThrow());
        assertThat(view.marks()).isEmpty();
    }

    @Test
    void aMarkNamesItsRampAndTheRampMustHaveTheMemberSoANewerRampWithoutItIsNotTouched() {
        CommandId first = rig.install("lounge", dusk("first", Set.of(kitchen)));
        CommandId second = rig.install("lounge", dusk("second", Set.of(bedroom)));
        CommandLedger ledger = rig.h.queues.ledger();
        CommandId nudge = new CommandId(new java.util.UUID(6, 6));

        ledger.markRebase(lounge, first, kitchen, nudge);
        ledger.markRebase(lounge, second, kitchen, nudge);
        rig.h.queues.rampLink()
            .rebaseRamp(lounge, second, kitchen, 150, null, rig.h.queues.rampLink().nextSettleStamp());

        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(view.id()).isEqualTo(second);
        assertThat(view.marks()).isEmpty();
        assertThat(view.plan().fromUnits()).isEqualTo(80 * 2.54);
        assertThat(view.bases()).doesNotContainKey(kitchen);
    }

    @Test
    void everyRampThatHoldsAMarkForANudgeIsFollowedUpAndGivesItBack() {
        rig.install("lounge", dusk("a", Set.of(kitchen)));
        rig.install("bedroom", dusk("b", Set.of(kitchen)));
        AtomicReference<Set<CommandId>> marks = new AtomicReference<>();
        rig.other = (command, context) -> {
            marks.set(java.util.stream.Stream.of("lounge", "bedroom")
                .flatMap(room -> rig.ramp(room).orElseThrow().marks().keySet().stream())
                .collect(java.util.stream.Collectors.toSet()));
            return new Outcome.Succeeded(false, 140);
        };

        CommandId nudge = rig.h.enqueue("kitchen", bump());
        rig.h.runNext("kitchen");

        assertThat(marks.get()).containsExactly(nudge);
        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(140.0);
        assertThat(rig.ramp("bedroom").orElseThrow().plan().fromUnits()).isEqualTo(140.0);
        assertThat(rig.ramp("lounge").orElseThrow().marks()).isEmpty();
        assertThat(rig.ramp("bedroom").orElseThrow().marks()).isEmpty();
    }

    @Test
    void everyRampThatHoldsAMarkIsClearedWhenTheNudgeFails() {
        rig.install("lounge", dusk("a", Set.of(kitchen)));
        rig.install("bedroom", dusk("b", Set.of(kitchen)));
        rig.other = (command, context) -> new Outcome.Failed(TIMEOUT);

        rig.h.enqueue("kitchen", bump());
        rig.h.runNext("kitchen");

        assertThat(rig.ramp("lounge").orElseThrow().marks()).isEmpty();
        assertThat(rig.ramp("bedroom").orElseThrow().marks()).isEmpty();
        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(80 * 2.54);
    }

    /** A ramp command that fails to start, or goes stale, as a test arranges. */
    private record BrokenRamp(AtomicBoolean broken, Optional<Duration> stale) implements RampCommand {

        @Override
        public String rampKey() {
            return "broken";
        }

        @Override
        public String fingerprint() {
            return "broken-body";
        }

        @Override
        public String name() {
            return "ramp";
        }

        @Override
        public Optional<CommandFamily> family() {
            return Optional.of(new CommandFamily(RampRig.LIGHTING));
        }

        @Override
        public Set<CommandFamily> dependsOn() {
            return Set.of(new CommandFamily(RampRig.LIGHTING));
        }

        @Override
        public boolean readsAtRunTime() {
            return false;
        }

        @Override
        public Optional<Duration> staleAfter() {
            return stale;
        }

        @Override
        public boolean covers(CommandSpec earlier) {
            return false;
        }

        @Override
        public Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
            return Optional.empty();
        }

        @Override
        public Object desired(Object before) {
            if (broken.get()) {
                throw new IllegalStateException("cannot read the level");
            }
            return before;
        }

        @Override
        public RampEffect onRamp(CommandFamily ramping) {
            return RampEffect.NONE;
        }
    }

    @Test
    void aRampCommandThatCannotBeginEndsFailedAndLeavesNoPendingEntoSoAReSendIsAFreshCommand() {
        AtomicBoolean broken = new AtomicBoolean();
        BrokenRamp spec = new BrokenRamp(broken, Optional.empty());
        CommandId first = rig.h.enqueue("lounge", spec);
        broken.set(true);

        rig.h.runNext("lounge");
        CommandId again = rig.h.enqueue("lounge", spec);

        assertThat(rig.h.outcome(first)).isEqualTo(Outcomes.failedInternally());
        assertThat(again).as("a fresh command").isNotEqualTo(first);
    }

    @Test
    void aRampCancelledWhileQueuedThatThenCannotBeginEndsCancelledNotFailed() {
        AtomicBoolean broken = new AtomicBoolean();
        CommandId id = rig.h.enqueue("lounge", new BrokenRamp(broken, Optional.empty()));
        RampCommands.cancel(rig.h.queues, lounge, null);
        broken.set(true);

        rig.h.runNext("lounge");

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
    }

    @Test
    void aRampCommandThatCouldGoStaleIsRejectedAtEnqueue() {
        assertThatThrownBy(() -> rig.h.enqueue("lounge",
            new BrokenRamp(new AtomicBoolean(), Optional.of(Duration.ofSeconds(5)))))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("must not go stale");
    }

    @Test
    void aRampThatReachesInstallWhileTheCurrentOnesEndIsTakenFailsAndTheCurrentOneGoesOn() {
        CommandId current = rig.install("lounge", dusk("dusk", Set.of()));
        rig.pointBehaviour = point -> new Outcome.Failed(TIMEOUT);
        rig.advance(Duration.ofSeconds(61));
        rig.tick("lounge");
        assertThat(rig.ramp("lounge").orElseThrow().phase()).isEqualTo(RampView.Phase.ENDING);

        CommandId newer = rig.h.enqueue("lounge", dusk("newer", Set.of()));
        rig.h.runNext("lounge");

        assertThat(rig.h.outcome(newer)).isInstanceOfSatisfying(Outcome.Failed.class, failed ->
            assertThat(failed.problem().extensions()).containsEntry("reason", "ramp-ending"));
        assertThat(rig.ramp("lounge").orElseThrow().id()).isEqualTo(current);
    }

    @Test
    void aThrowWhileANudgeMovesItsOwnRampStillFollowsUpTheMarkOnTheRampItIsAMemberOf() {
        rig.install("lounge", dusk("a", Set.of(kitchen)));
        rig.install("kitchen", dusk("k", Set.of()));
        AtomicInteger asked = new AtomicInteger();
        rig.other = (command, context) -> new Outcome.Succeeded(false, 140);
        FakeCommandSpec nudge = FakeCommandSpec.named("bump").family(RampRig.LIGHTING).onRamp(family ->
            new RampEffect.Rebase(applied -> {
                if (asked.getAndIncrement() == 0) {
                    throw new IllegalStateException("the first look breaks");
                }
                return (Integer) applied;
            })).build();

        rig.h.enqueue("kitchen", nudge);
        rig.h.runNext("kitchen");

        assertThat(asked.get()).as("both ramps were asked").isGreaterThanOrEqualTo(2);
        assertThat(rig.ramp("lounge").orElseThrow().marks()).isEmpty();
        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(140.0);
    }
}
