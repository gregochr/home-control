package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** How a ramp ends in the corners: cancelled while it waits, past its commit point, and at shutdown. */
class RampEdgesTest {

    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private RampRig rig;
    private ResourceId lounge;
    private ResourceQueue queue;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen");
        lounge = QueueHarness.room("lounge");
        queue = rig.h.queues.requireQueue(lounge);
    }

    @AfterEach
    void letGo() {
        release.countDown();
        threads.shutdownNow();
    }

    private RampSpec dusk(String key) {
        return rig.spec(key, RampRig.plan(RampRig.GLIDING, 80, 20, 60_000));
    }

    private void park() {
        entered.countDown();
        try {
            release.await(PATIENCE.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Runs the ramp command's starter on another thread, parked inside it, with the given result. */
    private CompletableFuture<Boolean> parkedStarter(boolean ongoing) throws InterruptedException {
        rig.rampExecutor = (command, context) -> {
            park();
            return ongoing ? new Outcome.Ongoing(((RampSpec) command.spec()).startedBy(context, false))
                : new Outcome.Failed(Problems.internal());
        };
        CompletableFuture<Boolean> ran = CompletableFuture.supplyAsync(() -> rig.h.runNext("lounge"), threads);
        assertThat(entered.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        return ran;
    }

    private void makePausing() {
        queue.underLock(() -> {
            queue.lane().active().endTaken();
            return Boolean.TRUE;
        });
    }

    @Test
    void aRampCancelledWhileItsStarterRunsEndsCancelledWhateverTheStarterReturns() throws Exception {
        CommandId id = rig.h.enqueue("lounge", dusk("dusk"));
        CompletableFuture<Boolean> ran = parkedStarter(false);

        RampCommands.cancel(rig.h.queues, lounge, null);
        release.countDown();
        Bounded.result(ran);

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
        assertThat(rig.ramp("lounge")).isEmpty();
    }

    @Test
    void aRampCancelledWhileItsStarterRunsAndThenAStopStillEndsCancelledNotAbandoned() throws Exception {
        CommandId id = rig.h.enqueue("lounge", dusk("dusk"));
        CompletableFuture<Boolean> ran = parkedStarter(true);
        RampCommands.cancel(rig.h.queues, lounge, null);
        rig.runner.stop();
        release.countDown();
        Bounded.result(ran);

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
    }

    @Test
    void aRampCancelledWhileItWaitsAndThenDroppedByShutdownEndsCancelledNotDroppedStale() {
        CommandId id = rig.h.enqueue("lounge", dusk("dusk"));
        RampCommands.cancel(rig.h.queues, lounge, null);

        rig.h.queues.shutdown(Duration.ZERO);

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
    }

    @Test
    void aRampCancelledWhileItWaitsAndThenSettledByTheStuckLockFallbackEndsCancelled() throws Exception {
        CommandId id = rig.h.enqueue("lounge", dusk("dusk"));
        RampCommands.cancel(rig.h.queues, lounge, null);
        CompletableFuture<Boolean> holder = CompletableFuture.supplyAsync(() -> queue.underLock(() -> {
            park();
            return Boolean.TRUE;
        }), threads);
        assertThat(entered.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();

        rig.h.queues.shutdown(Duration.ZERO);

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
        release.countDown();
        Bounded.result(holder);
        assertThat(rig.h.outcome(id)).as("settled once").isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
    }

    @Test
    void aRampThatReachesInstallWhileTheCurrentOneIsPastItsCommitPointFailsAndTheCurrentOneGoesOn() {
        CommandId current = rig.install("lounge", dusk("dusk"));
        makePausing();
        rig.h.queues.ledger().commitPausing(lounge, current);

        CommandId newer = rig.h.enqueue("lounge", dusk("newer"));
        rig.h.runNext("lounge");

        assertThat(rig.h.outcome(newer)).isInstanceOfSatisfying(Outcome.Failed.class, failed -> {
            assertThat(failed.problem().type()).isEqualTo(ProblemType.CONFLICT);
            assertThat(failed.problem().extensions()).containsEntry("reason", "ramp-ending");
        });
        assertThat(rig.ramp("lounge").orElseThrow().id()).isEqualTo(current);
    }

    @Test
    void aDeleteOfARampPastItsCommitPointStillCancelsTheRampsThatWaitAndThenAnswersEnding() {
        CommandId current = rig.install("lounge", dusk("dusk"));
        makePausing();
        rig.h.queues.ledger().commitPausing(lounge, current);
        CommandId waiting = rig.h.enqueue("lounge", dusk("later"));

        RampCommands.Cancellation answer = RampCommands.cancel(rig.h.queues, lounge, null);

        assertThat(answer).isEqualTo(new RampCommands.Cancellation.Ending(current));
        rig.h.runNext("lounge");
        assertThat(rig.h.outcome(waiting)).isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
    }

    @Test
    void aRepostOfARampThatIsInstalledIsAnsweredEvenWhileTheDeviceIsOfflineButANewRampIsRefused() {
        CommandId id = rig.install("lounge", dusk("dusk"));
        rig.h.offline.add(lounge);

        assertThat(rig.h.enqueue("lounge", dusk("dusk"))).isEqualTo(id);
        assertThatThrownBy(() -> rig.h.enqueue("lounge", dusk("other"))).isInstanceOfSatisfying(
            CommandRejectedException.class, rejected ->
                assertThat(rejected.problem().type()).isEqualTo(ProblemType.DEVICE_OFFLINE));
    }

    @Test
    void aPointIsNotAcceptedAfterTheRunnerHasStoppedEvenIfTheStopMissedTheQueue() throws Exception {
        rig.install("lounge", dusk("dusk"));
        CompletableFuture<Boolean> holder = CompletableFuture.supplyAsync(() -> queue.underLock(() -> {
            park();
            return Boolean.TRUE;
        }), threads);
        assertThat(entered.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        rig.runner.stop();
        release.countDown();
        Bounded.result(holder);

        boolean had = new RampOps(queue).tryEnqueuePoint(RampPoint.of(rig.ramp("lounge").orElseThrow().id(), 0,
            RampPoint.Kind.STEP));

        assertThat(had).isTrue();
        assertThat(queue.lane().noPoints()).isTrue();
        assertThat(rig.ramp("lounge")).as("the stop missed it, so shutdown will end it").isPresent();
    }

    @Test
    void theWaitOnARunningPointEndsWhenShutdownDropsThePoint() throws Exception {
        rig.install("lounge", dusk("dusk"));
        rig.pacer.next = view -> Optional.of(view.startTick());
        rig.pointBehaviour = point -> {
            park();
            return new Outcome.Succeeded(false, null);
        };
        rig.runner.wake();
        CompletableFuture<Boolean> ran = CompletableFuture.supplyAsync(() -> rig.h.runNext("lounge"), threads);
        assertThat(entered.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Void> cancelled =
            rig.h.queues.ledger().cancelRamp(lounge, CancelReason.DELETED, null, OptionalLong.empty());
        assertThat(cancelled).as("the cancel waits for the running point").isNotDone();

        rig.h.queues.shutdown(Duration.ZERO);

        assertThat(cancelled).as("shutdown dropped the point, so nothing is left to wait for").isDone();
        release.countDown();
        Bounded.result(ran);
    }

    @Test
    void aHoldThatIsQueuedWhenShutdownComesIsDroppedAndNeverRuns() {
        rig.install("lounge", dusk("dusk"));
        rig.pointBehaviour = point -> new Outcome.Succeeded(false,
            new PointApplied(100, null, false, rig.h.deps.ticker().getAsLong() + Duration.ofSeconds(10).toNanos()));
        rig.pacer.next = view -> Optional.of(view.startTick());
        rig.tick("lounge");
        RampCommands.cancel(rig.h.queues, lounge, null);
        assertThat(queue.lane().noPoints()).as("a hold was queued").isFalse();

        rig.h.queues.shutdown(Duration.ZERO);

        assertThat(queue.lane().noPoints()).isTrue();
        assertThat(rig.points).extracting(RampPoint::kind).doesNotContain(RampPoint.Kind.HOLD);
    }

    @Test
    void pointsAreInternalAndAFinishedOneLeavesNoTraceAnywhere() {
        CommandId ramp = rig.install("lounge", dusk("dusk"));
        rig.pacer.next = view -> Optional.of(view.startTick());
        rig.runner.wake();
        CommandId point = queue.underLock(() -> queue.lane().points()).getFirst().id();

        assertThat(rig.h.queues.status(point)).isEmpty();
        assertThat(rig.h.queues.sequenceOf(point)).isEmpty();
        assertThat(rig.h.state("lounge").pendingCommandId()).isNull();
        rig.h.runNext("lounge");

        assertThat(rig.h.queues.outcomes().find(point)).isEmpty();
        assertThat(rig.h.queues.outcomes().recent(null, null, 50)).extracting(listed -> listed.status().commandId())
            .doesNotContain(point);
        assertThat(rig.h.queues.status(ramp)).isPresent();
    }

    @Test
    void aSweepAndARunningBeforeLookupNeverSeeAPointAndSweepsOnlyTheCommandsBeforeTheSweeper() throws Exception {
        rig.install("lounge", dusk("dusk"));
        rig.pacer.next = view -> Optional.of(view.startTick());
        rig.pointBehaviour = point -> {
            park();
            return new Outcome.Succeeded(false, null);
        };
        rig.runner.wake();
        CompletableFuture<Boolean> ran = CompletableFuture.supplyAsync(() -> rig.h.runNext("lounge"), threads);
        assertThat(entered.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        FakeCommandSpec older = FakeCommandSpec.named("older").family(RampRig.LIGHTING).build();
        rig.h.enqueue("lounge", older);
        CommandId sweeper = rig.h.enqueue("lounge", FakeCommandSpec.named("sweeper").family(RampRig.LIGHTING).build());
        CommandFamily lighting = new CommandFamily(RampRig.LIGHTING);

        assertThat(rig.h.queues.runningBefore(lounge, lighting, sweeper)).as("the running point is not a command")
            .isEmpty();
        assertThat(rig.h.queues.supersedeQueued(lounge, lighting, sweeper).superseded()).isEqualTo(1);
        assertThat(rig.h.state("lounge").pendingCommandId()).isNotNull();

        release.countDown();
        Bounded.result(ran);
        assertThat(rig.points).hasSize(1);
    }

    @Test
    void thePendingCommandsAreTheRunningAndQueuedCommandsButNeverARunningPoint() throws Exception {
        rig.install("lounge", dusk("dusk"));
        rig.other = (command, context) -> {
            park();
            return new Outcome.Succeeded(false, null);
        };
        CommandId running = rig.h.enqueue("lounge", FakeCommandSpec.named("a").family("volume").build());
        CompletableFuture<Boolean> ran = CompletableFuture.supplyAsync(() -> rig.h.runNext("lounge"), threads);
        assertThat(entered.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        CommandId queued = rig.h.enqueue("lounge", FakeCommandSpec.named("b").family("volume").build());

        assertThat(queue.pendingCommands()).extracting(command -> command.id()).containsExactly(running, queued);

        release.countDown();
        Bounded.result(ran);
        rig.h.runNext("lounge");
        rig.pacer.next = view -> Optional.of(view.startTick());
        AtomicBoolean pointRan = new AtomicBoolean();
        AtomicReference<List<CommandId>> whileAPointRuns = new AtomicReference<>();
        rig.pointBehaviour = point -> {
            whileAPointRuns.set(queue.pendingCommands().stream().map(QueuedCommand::id).toList());
            pointRan.set(true);
            return new Outcome.Succeeded(false, null);
        };
        rig.runner.wake();
        rig.h.runNext("lounge");

        assertThat(pointRan).isTrue();
        assertThat(whileAPointRuns.get()).isEmpty();
    }

    @Test
    void theHeadWaitingSinceIsTheEarlierOfTheFirstCommandAndTheFirstPointEitherWayRound() {
        rig.install("lounge", dusk("dusk"));
        rig.pacer.next = view -> Optional.of(view.startTick());
        rig.runner.wake();
        long point = queue.headWaitingSince().orElseThrow();
        rig.advance(Duration.ofSeconds(1));
        rig.h.enqueue("lounge", FakeCommandSpec.named("later").family("volume").build());
        assertThat(queue.headWaitingSince()).as("the point came first").hasValue(point);

        RampRig other = new RampRig("lounge");
        other.install("lounge", other.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        other.h.enqueue("lounge", FakeCommandSpec.named("first").family("volume").build());
        long command = other.h.queues.requireQueue(QueueHarness.room("lounge")).headWaitingSince().orElseThrow();
        other.advance(Duration.ofSeconds(1));
        other.pacer.next = view -> Optional.of(view.startTick());
        other.runner.wake();
        assertThat(other.h.queues.requireQueue(QueueHarness.room("lounge")).headWaitingSince())
            .as("the command came first").hasValue(command);
    }
}
