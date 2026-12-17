package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.List;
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

        rig.h.queues.ledger().cancelRamp(QueueHarness.room("lounge"), CancelReason.DELETED, null)
            .get(30, TimeUnit.SECONDS);
        CommandId again = rig.install("kitchen", dusk("c"));

        assertThat(rig.h.outcome(first)).isInstanceOf(Outcome.Cancelled.class);
        assertThat(rig.ramp("kitchen").orElseThrow().id()).isEqualTo(again);
    }

    @Test
    void aLimitNeedsAProblemAndAtLeastOneRamp() {
        assertThatNullPointerException().isThrownBy(() -> new RampStart.Limit(1, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new RampStart.Limit(0, FULL));
    }
}
