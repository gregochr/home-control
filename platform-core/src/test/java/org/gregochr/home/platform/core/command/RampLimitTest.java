package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.List;
import java.util.OptionalLong;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.CancelReason;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The limit on how many ramps a service holds is enforced at the install, which is the only step that is atomic
 * across resources: a starter that counted the installed ramps could be passed by two ramps that start at once.
 */
class RampLimitTest {

    private static final Problem FULL = new Problem(ProblemType.CONFLICT, "Too many ramps", null,
        Map.of("reason", "ramp-limit"));

    private RampRig rig;
    private final ExecutorService threads = Executors.newFixedThreadPool(2);

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen");
        rig.rampExecutor = (command, context) -> new Outcome.Ongoing(
            ((RampSpec) command.spec()).startedBy(context, false).limitedTo(new RampStart.Limit(1, FULL)));
    }

    @AfterEach
    void tearDown() {
        threads.shutdownNow();
    }

    private RampSpec dusk(String key) {
        return rig.spec(key, RampRig.plan(RampRig.GLIDING, 80, 20, 60_000));
    }

    private long installed() {
        return List.of("lounge", "kitchen").stream().filter(room -> rig.ramp(room).isPresent()).count();
    }

    @Test
    void twoRampsThatStartTogetherOnDifferentRoomsCannotBothTakeTheLastSlot() throws Exception {
        CommandId lounge = rig.h.enqueue("lounge", dusk("a"));
        CommandId kitchen = rig.h.enqueue("kitchen", dusk("b"));
        // Both starters have run, and both saw a free slot, before either install: the gap a count in the starter has.
        CountDownLatch bothStarted = new CountDownLatch(2);
        CommandExecutor inner = rig.rampExecutor;
        rig.rampExecutor = (command, context) -> {
            Outcome.Executed started = inner.execute(command, context);
            bothStarted.countDown();
            if (!bothStarted.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the other starter never ran");
            }
            return started;
        };

        Future<Boolean> first = threads.submit(() -> rig.h.runNext("lounge"));
        Future<Boolean> second = threads.submit(() -> rig.h.runNext("kitchen"));
        first.get(30, TimeUnit.SECONDS);
        second.get(30, TimeUnit.SECONDS);

        assertThat(installed()).as("exactly one ramp installs").isEqualTo(1);
        CommandId loser = rig.ramp("lounge").isPresent() ? kitchen : lounge;
        assertThat(rig.h.outcome(loser)).isEqualTo(new Outcome.Failed(FULL));
    }

    @Test
    void aSecondRampOnTheSameRoomReplacesTheFirstAtTheLimit() {
        CommandId first = rig.install("lounge", dusk("a"));

        CommandId second = rig.install("lounge", dusk("b"));

        assertThat(rig.h.outcome(first)).isEqualTo(new Outcome.Cancelled(CancelReason.REPLACED, second));
        assertThat(rig.ramp("lounge").orElseThrow().id()).isEqualTo(second);
    }

    @Test
    void aRampThatEndsFreesItsSlotAndARefusedRampNeverHeldOne() throws Exception {
        CommandId first = rig.install("lounge", dusk("a"));
        CommandId refused = rig.install("kitchen", dusk("b"));
        assertThat(rig.h.outcome(refused)).isEqualTo(new Outcome.Failed(FULL));
        assertThat(rig.ramp("kitchen")).as("a refused ramp holds no slot").isEmpty();

        rig.h.queues.ledger().cancelRamp(QueueHarness.room("lounge"), CancelReason.DELETED, null, OptionalLong.empty())
            .get(30, TimeUnit.SECONDS);
        CommandId again = rig.install("kitchen", dusk("c"));

        assertThat(rig.h.outcome(first)).isInstanceOf(Outcome.Cancelled.class);
        assertThat(rig.ramp("kitchen").orElseThrow().id()).isEqualTo(again);
    }

    @Test
    void aReplacementKeepsItsSlotSoAnotherRoomCannotTakeItWhileTheReplacementInstalls() throws Exception {
        rig.install("lounge", dusk("a"));
        CommandId replacement = rig.h.enqueue("lounge", dusk("b"));
        CommandId other = rig.h.enqueue("kitchen", dusk("c"));
        CountDownLatch inWindow = new CountDownLatch(1);
        CountDownLatch otherDone = new CountDownLatch(1);
        long frozen = rig.h.clock.ticker().getAsLong();
        Thread test = Thread.currentThread();
        // The replacement reads the time in joinMembers, after the old ramp has ended and before the new one is held.
        rig.h.clock.tickWith(() -> {
            boolean installing = Thread.currentThread() != test && StackWalker.getInstance().walk(frames ->
                frames.anyMatch(frame -> "joinMembers".equals(frame.getMethodName())));
            if (installing) {
                inWindow.countDown();
                try {
                    if (!otherDone.await(30, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("the other install never finished");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return frozen;
        });

        Future<Boolean> replacing = threads.submit(() -> rig.h.runNext("lounge"));
        assertThat(inWindow.await(30, TimeUnit.SECONDS)).isTrue();
        rig.h.runNext("kitchen");
        otherDone.countDown();
        replacing.get(30, TimeUnit.SECONDS);

        assertThat(rig.h.outcome(other)).isEqualTo(new Outcome.Failed(FULL));
        assertThat(rig.ramp("kitchen")).isEmpty();
        assertThat(rig.ramp("lounge").orElseThrow().id()).isEqualTo(replacement);
        assertThat(rig.h.queues.rampLink().count()).isEqualTo(1);
    }

    @Test
    void aRefusedRampLeavesTheCountAsItWasAndAReplacementChainHoldsOneSlot() throws Exception {
        RampSpec wide = new RampSpec("wide", "wide-body", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), false,
            java.util.Set.of(QueueHarness.room("kitchen")), List.of(QueueHarness.room("kitchen")));
        CommandId refused = rig.h.enqueue("lounge", wide);
        CommandId newer = rig.install("kitchen", dusk("a"));

        rig.h.runNext("lounge");

        assertThat(rig.h.outcome(refused)).isEqualTo(new Outcome.Cancelled(CancelReason.REPLACED, newer));
        assertThat(rig.h.queues.rampLink().count()).as("the refused ramp took no slot").isEqualTo(1);
        rig.install("kitchen", dusk("b"));
        rig.install("kitchen", dusk("c"));
        assertThat(rig.h.queues.rampLink().count()).as("replacements hold one slot").isEqualTo(1);
        rig.h.queues.ledger().cancelRamp(QueueHarness.room("kitchen"), CancelReason.DELETED, null, OptionalLong.empty())
            .get(30, TimeUnit.SECONDS);
        assertThat(rig.h.queues.rampLink().count()).isZero();
    }

    @Test
    void aRampThatReplacesARampOnAnotherQueueIsAdmittedAtTheLimitAndTheOldOneEnds() throws Exception {
        CommandId old = rig.install("kitchen", dusk("a"));
        RampSpec wide = new RampSpec("wide", "wide-body", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), false,
            java.util.Set.of(QueueHarness.room("kitchen")), List.of(QueueHarness.room("kitchen")));
        CommandId newer = rig.h.enqueue("lounge", wide);

        rig.h.runNext("lounge");

        assertThat(rig.h.outcome(newer)).as("not refused: the slot it needs is the one it replaces").isNull();
        assertThat(rig.ramp("lounge").orElseThrow().id()).isEqualTo(newer);
        assertThat(rig.h.outcome(old)).isEqualTo(new Outcome.Cancelled(CancelReason.REPLACED, newer));
        assertThat(rig.h.queues.rampLink().count()).as("the replaced ramp's slot is free again").isEqualTo(1);
    }

    @Test
    void aRampThatReplacesNothingIsStillRefusedAtTheLimit() {
        rig.install("kitchen", dusk("a"));
        CommandId other = rig.h.enqueue("lounge", dusk("b"));

        rig.h.runNext("lounge");

        assertThat(rig.h.outcome(other)).isEqualTo(new Outcome.Failed(FULL));
    }

    @Test
    void aLimitNeedsAProblemAndAtLeastOneRamp() {
        assertThatNullPointerException().isThrownBy(() -> new RampStart.Limit(1, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new RampStart.Limit(0, FULL));
    }
}
