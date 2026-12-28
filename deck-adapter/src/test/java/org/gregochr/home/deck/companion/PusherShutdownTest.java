package org.gregochr.home.deck.companion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import ch.qos.logback.classic.Level;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.deck.testing.FakeCompanion.Gate;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The shutdown push: only the given values, first, within a budget measured on the monotonic ticker. */
class PusherShutdownTest {

    private static final Duration SPACING = PusherRig.SPACING;
    private static final PushResult DOWN = new PushResult.Down("refused");

    private PusherRig rig;
    private Instant start;

    @BeforeEach
    void startTheWorker() {
        rig = new PusherRig().started();
        start = rig.clock.instant();
    }

    @AfterEach
    void stopTheWorker() {
        rig.close();
    }

    private static Map<String, String> ordered(String... namesAndValues) {
        Map<String, String> values = new LinkedHashMap<>();
        for (int index = 0; index < namesAndValues.length; index += 2) {
            values.put(namesAndValues[index], namesAndValues[index + 1]);
        }
        return values;
    }

    private void awaitRunning(boolean running) {
        Eventually.await("the worker to be " + (running ? "running" : "stopped"),
            () -> rig.pusher.running() == running);
    }

    @Test
    void theShutdownPushSendsOnlyTheGivenValuesAheadOfAnythingPending() throws Exception {
        Gate gate = rig.companion.hold(1);
        rig.offer("a", "1");
        gate.awaitArrived();
        rig.offer("b", "1");

        CompletableFuture<Void> stopping = PusherRig.async(() -> rig.pusher.shutdown(
            ordered("hue_link", "offline", "sonos_link", "offline")));
        rig.waiter.awaitUntilRecorded(start.plus(Duration.ofSeconds(4)));
        gate.release();
        rig.advanceTo(start.plus(SPACING));
        rig.companion.awaitCalls(2);
        rig.advanceTo(start.plus(SPACING).plus(SPACING));
        rig.companion.awaitCalls(3);
        stopping.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        assertThat(rig.companion.pushed()).as("b, which was pending, is never sent")
            .containsExactly("a=1", "hue_link=offline", "sonos_link=offline");
        awaitRunning(false);
        assertThat(rig.companion.calls().get(1).deadline().remaining()).as("within the budget")
            .isLessThanOrEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void theShutdownPushSkipsWhatCompanionAlreadyHolds() throws Exception {
        rig.offer("hue_link", "offline");
        rig.companion.awaitCalls(1);
        rig.awaitStatus("hue_link", PushStatus.OK);

        assertThat(rig.scheduler.pendingTasks()).as("the resync is scheduled while running").isEqualTo(1);
        try (LogCapture log = new LogCapture()) {
            CompletableFuture<Void> stopping = PusherRig.async(() -> rig.pusher.shutdown(
                ordered("hue_link", "offline", "sonos_link", "offline")));
            rig.advanceTo(start.plus(SPACING));
            rig.companion.awaitCalls(2);
            stopping.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

            assertThat(rig.companion.pushed()).containsExactly("hue_link=offline", "sonos_link=offline");
            assertThat(rig.scheduler.pendingTasks()).as("shutdown cancels the resync").isZero();
            assertThat(log.messages()).as("a worker that stopped by itself is not interrupted")
                .noneMatch(message -> message.contains("did not stop in time"));
        }
    }

    @Test
    void theShutdownPushGivesUpWhenItsBudgetIsSpent() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig.companion.answerNext(DOWN);
            CompletableFuture<Void> stopping = PusherRig.async(() -> rig.pusher.shutdown(
                ordered("hue_link", "offline", "sonos_link", "offline", "a", "1")));
            rig.companion.awaitCalls(1);
            rig.waiter.awaitUntilRecorded(start.plus(SPACING));

            rig.scheduler.advance(Duration.ofSeconds(3));
            stopping.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

            assertThat(rig.companion.pushed()).as("nothing after the first is ever sent").containsExactly(
                "hue_link=offline");
            assertThat(log.messages()).filteredOn(message -> message.contains("ran out of time"))
                .containsExactly("The shutdown push ran out of time before sonos_link");
            awaitRunning(false);
            assertThat(rig.liveness.evaluate().healthy()).as("running out of time is an orderly end").isTrue();
            assertThat(log.events()).as("the worker ends cleanly, not by an exception")
                .noneMatch(event -> event.getLevel() == Level.ERROR);
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {3_600, -3_600})
    void aStepOfTheWallClockDoesNotSpendTheShutdownBudget(long step) throws Exception {
        CompletableFuture<Void> stopping = PusherRig.async(() -> rig.pusher.shutdown(
            ordered("hue_link", "offline", "sonos_link", "offline")));
        rig.companion.awaitCalls(1);
        rig.waiter.awaitUntilRecorded(start.plus(SPACING));
        rig.clock.jumpTo(rig.clock.instant().plusSeconds(step));

        rig.settle();
        assertThat(rig.companion.calls()).as("the 50 ms is on the ticker, which did not move").hasSize(1);
        rig.scheduler.advance(SPACING);
        rig.companion.awaitCalls(2);
        stopping.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        assertThat(rig.companion.pushed()).containsExactly("hue_link=offline", "sonos_link=offline");
    }

    @Test
    void aWorkerStuckInARequestIsInterruptedWhenTheBudgetAndGraceAreSpent() throws Exception {
        try (LogCapture log = new LogCapture()) {
            Gate gate = rig.companion.hold(1);
            rig.offer("a", "1");
            gate.awaitArrived();
            CompletableFuture<Void> stopping = PusherRig.async(() -> rig.pusher.shutdown(
                ordered("hue_link", "offline")));
            rig.waiter.awaitUntilRecorded(start.plus(Duration.ofSeconds(4)));

            rig.scheduler.advance(Duration.ofSeconds(4));
            stopping.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

            awaitRunning(false);
            assertThat(log.messages()).anyMatch(message -> message.contains("did not stop in time"));
        }
    }

    @Test
    void shuttingDownTwiceOrBeforeStartingDoesNothingTheSecondTime() {
        rig.pusher.shutdown(Map.of());
        awaitRunning(false);

        rig.pusher.shutdown(ordered("hue_link", "offline"));

        assertThat(rig.companion.calls()).isEmpty();
        PusherRig unstarted = new PusherRig();
        unstarted.pusher.shutdown(ordered("hue_link", "offline"));
        assertThat(unstarted.companion.calls()).isEmpty();
    }

    @Test
    void aShutdownNameThatIsNotConfiguredIsRefusedAndStopsNothing() {
        assertThatThrownBy(() -> rig.pusher.shutdown(Map.of("nope", "offline")))
            .isInstanceOf(IllegalArgumentException.class);

        assertThat(rig.pusher.running()).isTrue();
    }

    @Test
    void aSecondShutdownWhileTheFirstIsStillWorkingReturnsAtOnceAndChangesNothing() throws Exception {
        Gate gate = rig.companion.hold(1);
        rig.offer("a", "1");
        gate.awaitArrived();
        CompletableFuture<Void> first = PusherRig.async(() -> rig.pusher.shutdown(ordered("hue_link", "offline")));
        rig.waiter.awaitUntilRecorded(start.plus(Duration.ofSeconds(4)));

        PusherRig.within(() -> rig.pusher.shutdown(ordered("sonos_link", "offline")));
        gate.release();
        rig.advanceTo(start.plus(SPACING));
        rig.companion.awaitCalls(2);
        first.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        assertThat(rig.companion.pushed()).as("the second call's values were never taken")
            .containsExactly("a=1", "hue_link=offline");
    }

    @Test
    void theShutdownPushNeverWaitsPastItsBudgetForTheSpacing() throws Exception {
        PusherSettings slow = new PusherSettings(Duration.ofSeconds(5), Duration.ofSeconds(2), Duration.ofSeconds(1),
            Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofSeconds(2), Duration.ofSeconds(2));
        try (PusherRig slowRig = new PusherRig(slow, null).started()) {
            Instant begin = slowRig.clock.instant();
            CompletableFuture<Void> stopping = PusherRig.async(() -> slowRig.pusher.shutdown(
                ordered("hue_link", "offline", "sonos_link", "offline")));
            slowRig.companion.awaitCalls(1);
            slowRig.waiter.awaitUntilRecorded(begin.plus(Duration.ofSeconds(2)));

            slowRig.scheduler.advance(Duration.ofSeconds(2));
            stopping.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

            assertThat(slowRig.companion.pushed()).containsExactly("hue_link=offline");
        }
    }

    @Test
    void aCallerThatIsInterruptedWhileWaitingKeepsItsInterruptFlag() throws Exception {
        Gate gate = rig.companion.hold(1);
        rig.offer("a", "1");
        gate.awaitArrived();
        AtomicBoolean flagged = new AtomicBoolean();
        Thread caller = new Thread(() -> {
            rig.pusher.shutdown(ordered("hue_link", "offline"));
            flagged.set(Thread.currentThread().isInterrupted());
        }, "interrupted-shutdown");
        caller.start();
        rig.waiter.awaitUntilRecorded(start.plus(Duration.ofSeconds(4)));

        caller.interrupt();
        caller.join(TestPatience.NETWORK_SECONDS * 1_000L);

        assertThat(caller.isAlive()).isFalse();
        assertThat(flagged).isTrue();
        awaitRunning(false);
    }

    @Test
    void aWorkerThatDiedOfAnErrorDoesNotMakeShutdownWaitForTheBudget() throws Exception {
        try (PusherRig dying = new PusherRig(PusherSettings.defaults(Duration.ofSeconds(60)),
            (name, value, deadline) -> {
                throw new LinkageError("gone");
            }).started()) {
            dying.offer("a", "1");
            Thread worker = dying.pusher.workerThread();
            worker.join(TestPatience.NETWORK_SECONDS * 1_000L);
            assertThat(worker.isAlive()).isFalse();

            PusherRig.within(() -> dying.pusher.shutdown(Map.of()));

            assertThat(dying.pusher.running()).isFalse();
        }
    }
}
