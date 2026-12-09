package org.gregochr.home.deck.companion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.deck.testing.Eventually;
import org.gregochr.home.deck.testing.FakeCompanion.Gate;
import org.gregochr.home.deck.testing.LogCapture;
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

        CompletableFuture<Void> stopping = PusherRig.async(() -> rig.pusher.shutdown(
            ordered("hue_link", "offline", "sonos_link", "offline")));
        rig.advanceTo(start.plus(SPACING));
        rig.companion.awaitCalls(2);
        stopping.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        assertThat(rig.companion.pushed()).containsExactly("hue_link=offline", "sonos_link=offline");
    }

    @Test
    void theShutdownPushGivesUpWhenItsBudgetIsSpent() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig.companion.answerNext(DOWN);
            CompletableFuture<Void> stopping = PusherRig.async(() -> rig.pusher.shutdown(
                ordered("hue_link", "offline", "sonos_link", "offline")));
            rig.companion.awaitCalls(1);
            rig.waiter.awaitUntilRecorded(start.plus(SPACING));

            rig.scheduler.advance(Duration.ofSeconds(3));
            stopping.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

            assertThat(rig.companion.pushed()).as("the second value is never sent").containsExactly(
                "hue_link=offline");
            assertThat(log.messages()).anyMatch(message -> message.contains("ran out of time before sonos_link"));
            awaitRunning(false);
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

            rig.scheduler.advance(Duration.ofSeconds(3));
            assertThat(stopping.isDone()).as("still inside budget plus grace").isFalse();
            rig.scheduler.advance(Duration.ofSeconds(1));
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
}
