package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;
import static org.gregochr.home.platform.core.testing.TestPatience.SOCKET_SECONDS;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** {@code Prefer: wait} until a ramp has started (R21), and shutdown with ramps installed (R20, R10). */
class RampWaitAndShutdownTest {

    private static final Duration WAIT = Duration.ofSeconds(10);

    private final RampRig rig = new RampRig("lounge");
    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach
    void letGoOfTheParkedThreads() {
        release.countDown();
        threads.shutdownNow();
    }

    private RampSpec dusk() {
        return rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000));
    }

    private void park() {
        entered.countDown();
        try {
            release.await(SOCKET_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void untilStartedAnswersAtTheInstallWhileUntilFinalKeepsWaiting() {
        CommandId id = rig.h.enqueue("lounge", dusk());
        CompletableFuture<OutcomeStore.Started> started = rig.h.queues.outcomes().awaitStarted(id, WAIT);
        CompletableFuture<CommandStatus> finalOne = rig.h.queues.outcomes().await(id, WAIT, WaitMode.UNTIL_FINAL);
        CompletableFuture<CommandStatus> plain = rig.h.queues.outcomes().await(id, WAIT);
        assertThat(started).isNotDone();

        rig.h.runNext("lounge");

        assertThat(started).isDone();
        assertThat(started.join().status().phase()).isEqualTo(CommandStatus.Phase.RUNNING);
        assertThat(started.join().status().commandId()).isEqualTo(id);
        assertThat(finalOne).as("an installed ramp is not final").isNotDone();
        assertThat(plain).isNotDone();

        RampCommands.cancel(rig.h.queues, QueueHarness.room("lounge"), null);

        assertThat(finalOne.join().outcome()).isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
        assertThat(plain).isDone();
    }

    @Test
    void untilStartedOnARampAlreadyInstalledAnswersAtOnce() {
        CommandId id = rig.install("lounge", dusk());

        assertThat(rig.h.queues.outcomes().await(id, WAIT, WaitMode.UNTIL_STARTED)).isDone();
        assertThat(rig.h.queues.outcomes().await(id, WAIT, WaitMode.UNTIL_FINAL)).isNotDone();
    }

    @Test
    void aRampWhoseStarterIsStillHeldDoesNotAnswerUntilStartedAndAnswersOnceInstalled() throws Exception {
        rig.h.behaviour = (command, context) -> {
            park();
            return new Outcome.Ongoing(new RampStart("dusk", "dusk-body", dusk().plan(),
                context.clock().instant(), RampClock.startTick(context, context.clock().instant()), 80, false, false,
                java.util.Set.of(), java.util.List.of()));
        };
        CommandId id = rig.h.enqueue("lounge", dusk());
        CompletableFuture<Boolean> ran = CompletableFuture.supplyAsync(() -> rig.h.runNext("lounge"), threads);
        assertThat(entered.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();

        CompletableFuture<OutcomeStore.Started> started = rig.h.queues.outcomes().awaitStarted(id, WAIT);

        assertThat(rig.h.queues.status(id).orElseThrow().phase()).as("running, but resolving").isEqualTo(
            CommandStatus.Phase.RUNNING);
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(started).as("no RampView yet").isNotDone();

        release.countDown();
        ran.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);

        OutcomeStore.Started answer = started.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);
        assertThat(answer.status().phase()).isEqualTo(CommandStatus.Phase.RUNNING);
        assertThat(answer.installed()).isTrue();
        assertThat(rig.ramp("lounge")).isPresent();
    }

    @Test
    void shuttingDownDrainsNoRampAndEndsItAbandonedWithItsStateClearedAndNoMorePoints() {
        CommandId id = rig.install("lounge", dusk());
        rig.pacer.next = view -> java.util.Optional.of(view.startTick());
        rig.runner.wake();

        rig.runner.stop();
        rig.h.queues.shutdown(Duration.ZERO);

        assertThat(rig.h.outcome(id)).isInstanceOf(Outcome.Abandoned.class);
        assertThat(rig.h.state("lounge").ramp()).isNull();
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.h.queues.queueFor(QueueHarness.room("lounge")).orElseThrow().headWaitingSince()).isEmpty();
    }

    @Test
    void aRampIsSettledByTheAbortAloneWhenNoStopCameFirst() {
        CommandId id = rig.install("lounge", dusk());
        rig.runner.wake();

        rig.h.queues.shutdown(Duration.ZERO);

        assertThat(rig.h.outcome(id)).isInstanceOf(Outcome.Abandoned.class);
        assertThat(rig.h.state("lounge").ramp()).isNull();
        assertThat(rig.ramp("lounge")).isEmpty();
    }

    @Test
    void aQueueWhoseLockIsHeldIsSkippedByTheStopAndItsRampIsSettledByTheStuckLockPath() throws Exception {
        CommandId id = rig.install("lounge", dusk());
        rig.h.enqueue("lounge", FakeCommandSpec.named("filler").family("volume").build());
        FakeCommandSpec parker = FakeCommandSpec.named("parker").family("volume").covers(earlier -> {
            park();
            return false;
        }).build();
        CompletableFuture<CommandId> stuck = CompletableFuture.supplyAsync(() -> rig.h.enqueue("lounge", parker),
            threads);
        assertThat(entered.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();

        rig.runner.stop();
        assertThat(rig.ramp("lounge")).as("the stop could not take the lock").isPresent();

        rig.h.queues.shutdown(Duration.ZERO);
        assertThat(rig.h.outcome(id)).isInstanceOf(Outcome.Abandoned.class);

        release.countDown();
        stuck.handle((value, failure) -> value).get(PATIENCE.toSeconds(), TimeUnit.SECONDS);

        assertThat(rig.h.outcome(id)).as("settled once").isInstanceOf(Outcome.Abandoned.class);
        assertThat(rig.h.state("lounge").ramp()).isNull();
        assertThat(rig.ramp("lounge")).isEmpty();
    }
}
