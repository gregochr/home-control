package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.CancelReason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A ramp past its commit point cannot be cancelled, so a newcomer that overlaps it does not replace it: it fails
 * the way a ramp on a queue whose own ramp is past its commit point does, and the limit is never above its maximum.
 */
class RampOverlapCommittedTest {

    private static final Problem FULL = new Problem(ProblemType.CONFLICT, "Too many ramps", null,
        Map.of("reason", "ramp-limit"));

    private RampRig rig;
    private ResourceId kitchen;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen");
        kitchen = QueueHarness.room("kitchen");
    }

    private void limitTo(int max) {
        rig.rampExecutor = (command, context) -> new Outcome.Ongoing(
            ((RampSpec) command.spec()).startedBy(context, false).limitedTo(new RampStart.Limit(max, FULL)));
    }

    private RampSpec dusk(String key) {
        return rig.spec(key, RampRig.plan(RampRig.GLIDING, 80, 20, 60_000));
    }

    private RampSpec overKitchen() {
        return new RampSpec("wide", "wide-body", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), false,
            Set.of(kitchen), List.of(kitchen));
    }

    private void commit(ResourceId room, CommandId ramp) {
        ResourceQueue queue = rig.h.queues.requireQueue(room);
        queue.underLock(() -> {
            queue.lane().active().endTaken();
            return Boolean.TRUE;
        });
        assertThat(rig.h.queues.ledger().commitPausing(room, ramp)).isTrue();
    }

    /** Counts the installs that got as far as joining their members, which a newcomer that was refused never does. */
    private AtomicInteger installsStarted() {
        AtomicInteger started = new AtomicInteger();
        long frozen = rig.h.clock.ticker().getAsLong();
        rig.h.clock.tickWith(() -> {
            if (StackWalker.getInstance().walk(frames ->
                frames.anyMatch(frame -> "joinMembers".equals(frame.getMethodName())))) {
                started.incrementAndGet();
            }
            return frozen;
        });
        return started;
    }

    private void assertRampEnding(CommandId id) {
        assertThat(rig.h.outcome(id)).isInstanceOfSatisfying(Outcome.Failed.class, failed -> {
            assertThat(failed.problem().type()).isEqualTo(ProblemType.CONFLICT);
            assertThat(failed.problem().extensions()).containsEntry("reason", "ramp-ending");
        });
    }

    @Test
    void aCommittedOverlapAtTheLimitRefusesTheNewcomerAndTheCountStaysAtTheMaximum() {
        limitTo(1);
        CommandId committed = rig.install("kitchen", dusk("a"));
        commit(kitchen, committed);
        AtomicInteger started = installsStarted();

        CommandId newcomer = rig.install("lounge", overKitchen());

        assertThat(started).as("the newcomer is refused before it installs, so it is never counted").hasValue(0);
        assertRampEnding(newcomer);
        assertThat(rig.ramp("lounge")).as("the newcomer holds no ramp").isEmpty();
        assertThat(rig.ramp("kitchen").orElseThrow().id()).as("the committed ramp goes on").isEqualTo(committed);
        assertThat(rig.h.queues.rampLink().count()).isEqualTo(1);
    }

    @Test
    void aCommittedOverlapWithRoomToSpareStillRefusesTheNewcomerSoTheTwoNeverRunTogether() {
        CommandId committed = rig.install("kitchen", dusk("a"));
        commit(kitchen, committed);
        AtomicInteger started = installsStarted();

        CommandId newcomer = rig.install("lounge", overKitchen());

        assertThat(started).as("the newcomer is refused before it installs, so it is never counted").hasValue(0);
        assertRampEnding(newcomer);
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.ramp("kitchen").orElseThrow().id()).isEqualTo(committed);
        assertThat(rig.h.queues.rampLink().count()).isEqualTo(1);
    }

    @Test
    void anOverlapThatIsNotCommittedIsStillReplaced() {
        limitTo(1);
        CommandId older = rig.install("kitchen", dusk("a"));

        CommandId newcomer = rig.install("lounge", overKitchen());

        assertThat(rig.h.outcome(older)).isEqualTo(new Outcome.Cancelled(CancelReason.REPLACED, newcomer));
        assertThat(rig.ramp("lounge").orElseThrow().id()).isEqualTo(newcomer);
        assertThat(rig.h.queues.rampLink().count()).isEqualTo(1);
    }

    @Test
    void anOverlapThatCommitsAfterTheNewcomersCheckAndBeforeItsCancelEndsTheNewcomerInstead() {
        limitTo(1);
        CommandId committed = rig.install("kitchen", dusk("a"));
        CommandId newcomer = rig.h.enqueue("lounge", overKitchen());
        long frozen = rig.h.clock.ticker().getAsLong();
        AtomicBoolean done = new AtomicBoolean();
        // joinMembers runs after the refusal check and the admission, and before the cancel of the overlap.
        rig.h.clock.tickWith(() -> {
            boolean installing = StackWalker.getInstance().walk(frames ->
                frames.anyMatch(frame -> "joinMembers".equals(frame.getMethodName())));
            if (installing && done.compareAndSet(false, true)) {
                commit(kitchen, committed);
            }
            return frozen;
        });

        rig.h.runNext("lounge");

        assertThat(done).isTrue();
        assertRampEnding(newcomer);
        assertThat(rig.ramp("lounge")).as("the newcomer gave way").isEmpty();
        assertThat(rig.ramp("kitchen").orElseThrow().id()).isEqualTo(committed);
        assertThat(rig.h.queues.rampLink().count()).isEqualTo(1);
    }

    @Test
    void givingWayEndsNothingWhenTheNewcomerIsNotTheInstalledRampOrNoRampIsInstalled() {
        CommandId installed = rig.install("kitchen", dusk("a"));
        ResourceQueue lounge = rig.h.queues.requireQueue(QueueHarness.room("lounge"));
        ResourceQueue kitchenQueue = rig.h.queues.requireQueue(kitchen);

        lounge.underLock(() -> {
            lounge.lane().giveWay(installed);
            return Boolean.TRUE;
        });
        kitchenQueue.underLock(() -> {
            kitchenQueue.lane().giveWay(new CommandId(java.util.UUID.randomUUID()));
            return Boolean.TRUE;
        });

        assertThat(rig.ramp("kitchen").orElseThrow().id()).isEqualTo(installed);
        assertThat(rig.h.outcome(installed)).isNull();
    }
}
