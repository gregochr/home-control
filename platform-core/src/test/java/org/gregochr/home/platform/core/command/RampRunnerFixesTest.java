package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The runner's wake-ups, its lock manners, the end of a ramp past its commit point, and the spacing of its ends. */
class RampRunnerFixesTest {

    private static final Problem TIMEOUT = new Problem(ProblemType.DEVICE_TIMEOUT, "Timeout", "no answer",
        java.util.Map.of());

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

    private RampSpec dusk() {
        return rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000));
    }

    private CompletableFuture<Boolean> holdTheLock() throws InterruptedException {
        CompletableFuture<Boolean> holder = CompletableFuture.supplyAsync(() -> queue.underLock(() -> {
            entered.countDown();
            try {
                release.await(PATIENCE.toSeconds(), TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return Boolean.TRUE;
        }), threads);
        assertThat(entered.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        return holder;
    }

    private <T> void locked(Runnable change) {
        queue.underLock(() -> {
            change.run();
            return Boolean.TRUE;
        });
    }

    @Test
    void aPokeDuringAPassIsNotReplacedByTheLaterWakeThePassAsksFor() {
        rig.install("lounge", dusk());
        rig.advance(Duration.ZERO);
        AtomicInteger asked = new AtomicInteger();
        AtomicBoolean poked = new AtomicBoolean();
        rig.pacer.next = view -> {
            asked.incrementAndGet();
            if (!poked.getAndSet(true)) {
                rig.runner.poke();
            }
            return Optional.of(view.startTick() + Duration.ofMinutes(10).toNanos());
        };

        rig.runner.wake();
        assertThat(asked).hasValue(1);
        rig.advance(Duration.ZERO);

        assertThat(asked).as("the poke left a wake due now").hasValue(2);
    }

    @Test
    void aWakeNeverWaitsForAQueueLockWhenItsDeviceHasGoneAndEndsTheRampAtALaterWake() throws Exception {
        CommandId id = rig.install("lounge", dusk());
        rig.advance(Duration.ZERO);
        rig.h.store.update(lounge, state -> state.withReported(GoneState.of("lounge")));
        CompletableFuture<Boolean> holder = holdTheLock();

        Bounded.result(CompletableFuture.runAsync(rig.runner::wake, threads));

        assertThat(rig.ramp("lounge")).as("the lock was busy, so nothing ended yet").isPresent();
        release.countDown();
        Bounded.result(holder);
        rig.advance(Duration.ofMillis(300));

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.RESOURCE_GONE, null));
    }

    private CommandId installPausing() {
        CommandId id = rig.install("lounge", dusk());
        locked(() -> queue.lane().active().endTaken());
        assertThat(rig.h.queues.ledger().commitPausing(lounge, id)).isTrue();
        return id;
    }

    @Test
    void aRampPastItsCommitPointWhoseDeviceIsGoneFailsAsItsPauseThatNeverLanded() {
        CommandId id = installPausing();
        rig.h.store.update(lounge, state -> state.withReported(GoneState.of("lounge")));

        rig.runner.wake();

        assertThat(rig.h.outcome(id)).isInstanceOfSatisfying(Outcome.Failed.class, failed ->
            assertThat(failed.problem().extensions()).containsEntry(Problems.FAILED_STEP, "ramp/pause"));
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.h.state("lounge").ramp()).isNull();
    }

    @Test
    void aRampPastItsCommitPointWhoseDeviceStaysOfflinePastTheGraceFailsAndNotBefore() {
        CommandId id = installPausing();
        rig.h.offline.add(lounge);
        rig.advance(Duration.ofSeconds(60 + 59));

        rig.runner.wake();
        assertThat(rig.ramp("lounge")).as("still within the end and its grace").isPresent();

        rig.advance(Duration.ofSeconds(2));
        rig.runner.wake();

        assertThat(rig.h.outcome(id)).isInstanceOf(Outcome.Failed.class);
        assertThat(rig.ramp("lounge")).isEmpty();
    }

    @Test
    void anEndThatDidNotLandIsNotTriedAgainUntilTheSpacingHasPassed() {
        rig.install("lounge", dusk());
        rig.pointBehaviour = point -> new Outcome.Failed(TIMEOUT);
        rig.advance(Duration.ofSeconds(61));
        rig.tick("lounge");
        assertThat(rig.points).extracting(RampPoint::kind).containsExactly(RampPoint.Kind.END);

        rig.tick("lounge");
        rig.advance(Duration.ofMillis(100));
        rig.tick("lounge");
        assertThat(rig.points).as("100 ms later").hasSize(1);

        rig.advance(Duration.ofMillis(200));
        rig.tick("lounge");
        assertThat(rig.points).as("250 ms after the failure").hasSize(2);
    }

    @Test
    void aRampThatGoesNowhereIsNotPacedAndIssuesOnlyItsEnd() {
        AtomicInteger asked = new AtomicInteger();
        rig.pacer.next = view -> {
            asked.incrementAndGet();
            return Optional.of(view.startTick());
        };
        RampSpec still = new RampSpec("still", "b", RampRig.plan(RampRig.GLIDING, 50, 50, 60_000), true, Set.of(),
            List.of());
        CommandId id = rig.install("lounge", still);

        rig.tick("lounge");
        assertThat(rig.points).as("no step for a ramp that goes nowhere").isEmpty();
        rig.advance(Duration.ofSeconds(61));
        rig.tick("lounge");

        assertThat(asked).as("the pacer is not asked about it").hasValue(0);
        assertThat(rig.points).extracting(RampPoint::kind).containsExactly(RampPoint.Kind.END);
        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Succeeded(true, null));
    }

    @Test
    void aSweepByACommandCancelsTheRampsAcceptedBeforeItAndSparesThoseAcceptedAfter() {
        CommandId older = rig.h.enqueue("lounge", rig.spec("older", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        CommandId allOff = rig.h.enqueue("kitchen", FakeCommandSpec.named("all-off").family("power").build());
        CommandId newer = rig.h.enqueue("lounge", rig.spec("newer", RampRig.plan(RampRig.GLIDING, 70, 10, 60_000)));

        rig.h.queues.ledger().cancelRamp(lounge, CancelReason.ALL_OFF, allOff,
            rig.h.queues.ledger().sequenceOf(allOff));
        rig.h.runNext("lounge");
        rig.h.runNext("lounge");

        assertThat(rig.h.outcome(older)).isEqualTo(new Outcome.Cancelled(CancelReason.ALL_OFF, allOff));
        assertThat(rig.ramp("lounge").orElseThrow().id()).isEqualTo(newer);
    }

    @Test
    void anInstalledRampIsCancelledOrRebasedOnlyIfItIsStillTheOneJudged() {
        CommandId judged = rig.install("lounge", dusk());
        CommandId stranger = new CommandId(new UUID(7, 7));

        rig.h.queues.ledger().cancelInstalledRamp(lounge, stranger, CancelReason.EXTERNAL_CHANGE, null,
            OptionalLong.empty());
        rig.h.queues.rampLink().rebaseRamp(lounge, stranger, QueueHarness.room("kitchen"), 150, null,
            rig.h.queues.rampLink().nextSettleStamp());
        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(80 * 2.54);

        rig.h.queues.rampLink().rebaseRamp(lounge, judged, QueueHarness.room("kitchen"), 150,
            new CommandId(new UUID(8, 8)), rig.h.queues.rampLink().nextSettleStamp());
        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).as("a nudge whose mark is gone")
            .isEqualTo(80 * 2.54);

        rig.h.queues.ledger().cancelInstalledRamp(lounge, judged, CancelReason.EXTERNAL_CHANGE, null,
            OptionalLong.empty());
        assertThat(rig.h.outcome(judged)).isEqualTo(new Outcome.Cancelled(CancelReason.EXTERNAL_CHANGE, null));
    }

    @Test
    void aRampThatGoesNowhereEndsEvenWhenThePacerHasNoBudget() {
        rig.pacer.budget = 0;
        RampSpec still = new RampSpec("still", "b", RampRig.plan(RampRig.GLIDING, 50, 50, 60_000), true, Set.of(),
            List.of());
        CommandId id = rig.install("lounge", still);

        rig.advance(Duration.ofSeconds(61));
        rig.tick("lounge");

        assertThat(rig.points).extracting(RampPoint::kind).containsExactly(RampPoint.Kind.END);
        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Succeeded(true, null));
    }

    @Test
    void anEndThatDidNotLandFailsTheRampAtItsGraceEvenWhenThePacerWithholdsEveryPoint() {
        CommandId id = rig.install("lounge", dusk());
        rig.pointBehaviour = point -> new Outcome.Failed(TIMEOUT);
        rig.advance(Duration.ofSeconds(61));
        rig.tick("lounge");
        assertThat(rig.points).extracting(RampPoint::kind).containsExactly(RampPoint.Kind.END);
        rig.pacer.budget = 0;

        rig.advance(Duration.ofSeconds(58));
        rig.runner.wake();
        assertThat(rig.ramp("lounge")).as("inside the grace").isPresent();

        rig.advance(Duration.ofSeconds(3));
        rig.runner.wake();

        assertThat(rig.h.outcome(id)).isInstanceOf(Outcome.Failed.class);
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.points).as("no point was needed").hasSize(1);
    }

    @Test
    void theStuckLockFallbackFencesThePointThatIsRunning() {
        CommandId id = rig.install("lounge", dusk());
        ResourceQueue queue = rig.h.queues.queueFor(lounge).orElseThrow();
        AtomicBoolean fencedBefore = new AtomicBoolean();
        AtomicBoolean fencedAfter = new AtomicBoolean();
        rig.pointBehaviour = point -> {
            fencedBefore.set(point.fenced());
            queue.settleWithoutLock();
            fencedAfter.set(point.fenced());
            return new Outcome.Failed(TIMEOUT);
        };
        rig.pacer.next = ramp -> Optional.of(ramp.startTick());

        rig.tick("lounge");

        assertThat(rig.points).hasSize(1);
        assertThat(fencedBefore).isFalse();
        assertThat(fencedAfter).as("fenced from the abandoned snapshot").isTrue();
        assertThat(rig.h.outcome(id)).isInstanceOf(Outcome.Abandoned.class);
    }
}
