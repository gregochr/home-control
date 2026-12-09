package org.gregochr.home.deck.companion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import ch.qos.logback.classic.Level;
import org.gregochr.home.deck.testing.Eventually;
import org.gregochr.home.deck.testing.FakeCompanion.Gate;
import org.gregochr.home.deck.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The pusher against a fake Companion on manual time: dedupe, coalescing, the in-flight reversal, the 50 ms spacing,
 * the deadline, 404 and 4xx handling, Companion down and back, the resync and the shutdown push. Every wait is a
 * deadline on the monotonic ticker, so each timing rule also has a test that steps the wall clock an hour either way
 * and shows nothing moves.
 */
class PusherTest {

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
    void aValueIsSentOnceAndOfferingTheSameValueAgainSendsNothing() {
        rig.offer("a", "1");
        rig.companion.awaitCalls(1);
        rig.awaitStatus("a", PushStatus.OK);

        rig.offer("a", "1");
        rig.settle();

        assertThat(rig.companion.pushed()).containsExactly("a=1");
        assertThat(rig.pusher.report()).containsEntry("pending", 0);
    }

    @Test
    void aBurstOfChangesWhileARequestIsInFlightSendsOnlyTheLatestAfterIt() throws InterruptedException {
        Gate gate = rig.companion.hold(1);
        rig.offer("a", "1");
        gate.awaitArrived();

        rig.offer("a", "2");
        rig.offer("a", "3");
        rig.offer("a", "4");
        gate.release();
        rig.advanceTo(start.plus(SPACING));
        rig.companion.awaitCalls(2);
        rig.awaitStatus("a", PushStatus.OK);
        rig.settle();

        assertThat(rig.companion.pushed()).containsExactly("a=1", "a=4");
    }

    @Test
    void aValueThatChangesBackWhileItsReversalIsInFlightIsSentAgain() throws InterruptedException {
        rig.offer("a", "0");
        rig.companion.awaitCalls(1);
        rig.awaitStatus("a", PushStatus.OK);
        Gate gate = rig.companion.hold(2);
        rig.offer("a", "1");
        rig.advanceTo(start.plus(SPACING));
        gate.awaitArrived();

        rig.offer("a", "0");
        gate.release();
        rig.advanceTo(start.plus(SPACING).plus(SPACING));
        rig.companion.awaitCalls(3);
        rig.awaitStatus("a", PushStatus.OK);

        assertThat(rig.companion.pushed()).containsExactly("a=0", "a=1", "a=0");
    }

    @Test
    void offeringNeverWaitsForARequestThatIsInFlight() throws Exception {
        Gate gate = rig.companion.hold(1);
        rig.offer("a", "1");
        gate.awaitArrived();

        PusherRig.within(() -> rig.pusher.offer(Map.of("b", "1")));
        PusherRig.within(() -> rig.pusher.status("b"));
        PusherRig.within(() -> rig.pusher.report());
        PusherRig.within(rig.pusher::resync);

        assertThat(rig.companion.calls()).as("the request is still in flight").hasSize(1);
        gate.release();
    }

    @Test
    void requestsStartAtLeastFiftyMillisecondsApartAndInTheOrderTheBecamePending() throws InterruptedException {
        rig.pusher.offer(ordered("b", "1", "a", "1", "c", "1"));
        rig.companion.awaitCalls(1);
        rig.waiter.awaitUntilRecorded(start.plus(SPACING));
        rig.settle();
        assertThat(rig.companion.calls()).hasSize(1);

        rig.scheduler.advance(Duration.ofMillis(49));
        rig.settle();
        assertThat(rig.companion.calls()).as("49 ms after the first start").hasSize(1);
        rig.scheduler.advance(Duration.ofMillis(1));
        rig.companion.awaitCalls(2);

        rig.waiter.awaitUntilRecorded(start.plus(SPACING).plus(SPACING));
        rig.settle();
        assertThat(rig.companion.calls()).hasSize(2);
        rig.scheduler.advance(Duration.ofMillis(49));
        rig.settle();
        assertThat(rig.companion.calls()).as("49 ms after the second start").hasSize(2);
        rig.scheduler.advance(Duration.ofMillis(1));
        rig.companion.awaitCalls(3);

        assertThat(rig.companion.pushed()).containsExactly("b=1", "a=1", "c=1");
    }

    @Test
    void eachRequestGetsAnOverallDeadlineOfTwoSeconds() {
        rig.offer("a", "1");
        rig.companion.awaitCalls(1);

        assertThat(rig.companion.calls().getFirst().deadline().remaining()).isEqualTo(Duration.ofSeconds(2));
    }

    @ParameterizedTest
    @ValueSource(longs = {3_600, -3_600})
    void aStepOfTheWallClockDoesNotChangeTheDeadlineOrTheSpacing(long step) {
        rig.clock.jumpTo(rig.clock.instant().plusSeconds(step));
        rig.pusher.offer(ordered("a", "1", "b", "1"));
        rig.companion.awaitCalls(1);
        assertThat(rig.companion.calls().getFirst().deadline().remaining()).isEqualTo(Duration.ofSeconds(2));

        rig.clock.jumpTo(rig.clock.instant().plusSeconds(-step));
        rig.settle();
        assertThat(rig.companion.calls()).as("stepping back does not satisfy the 50 ms either").hasSize(1);
        rig.scheduler.advance(SPACING);
        rig.companion.awaitCalls(2);

        assertThat(rig.companion.calls().get(1).deadline().remaining()).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void companionDownIsLoggedOnceTheValueIsKeptTheBackoffDoublesAndEverythingIsSentAgainOnReturn()
            throws InterruptedException {
        try (LogCapture log = new LogCapture()) {
            rig.offer("a", "0");
            rig.companion.awaitCalls(1);
            rig.awaitStatus("a", PushStatus.OK);
            rig.companion.answerNext(DOWN, DOWN, DOWN);

            rig.offer("b", "1");
            rig.advanceTo(start.plus(SPACING));
            rig.companion.awaitCalls(2);
            assertThat(rig.pusher.status("b")).as("the value is kept").isEqualTo(PushStatus.PENDING);
            assertThat(rig.pusher.report()).containsEntry("reachable", false);

            retryAfter(Duration.ofSeconds(1), 2);
            retryAfter(Duration.ofSeconds(2), 3);
            retryAfter(Duration.ofSeconds(4), 4);

            rig.awaitStatus("b", PushStatus.OK);
            assertThat(rig.pusher.report()).containsEntry("reachable", true);
            rig.advanceTo(rig.clock.instant().plus(SPACING));
            rig.companion.awaitCalls(6);
            rig.awaitStatus("a", PushStatus.OK);

            assertThat(rig.companion.pushed()).containsExactly("a=0", "b=1", "b=1", "b=1", "b=1", "a=0");
            assertThat(log.events()).filteredOn(event -> event.getLevel() == Level.WARN).hasSize(1);
            assertThat(log.events()).filteredOn(event -> event.getLevel() == Level.INFO).hasSize(1);
        }
    }

    /**
     * The request that has just failed was sent at the clock's present moment. The worker waits out the 50 ms
     * spacing and then the backoff; nothing is sent until the backoff is over, then one request is.
     */
    private void retryAfter(Duration backoff, int callsSoFar) throws InterruptedException {
        Instant failedAt = rig.clock.instant();
        rig.advanceTo(failedAt.plus(SPACING));
        rig.waiter.awaitUntilRecorded(failedAt.plus(backoff));
        rig.settle();
        assertThat(rig.companion.calls()).as("nothing before the backoff of " + backoff).hasSize(callsSoFar);
        rig.scheduler.advance(Duration.between(rig.clock.instant(), failedAt.plus(backoff)));
        rig.companion.awaitCalls(callsSoFar + 1);
    }

    @Test
    void theBackoffStartsAgainAtOneSecondAfterASuccess() throws InterruptedException {
        rig.companion.answerNext(DOWN, DOWN);
        rig.offer("a", "1");
        rig.companion.awaitCalls(1);
        retryAfter(Duration.ofSeconds(1), 1);
        retryAfter(Duration.ofSeconds(2), 2);
        rig.awaitStatus("a", PushStatus.OK);
        rig.companion.answerNext(DOWN);

        rig.offer("b", "1");
        rig.advanceTo(rig.clock.instant().plus(SPACING));
        rig.companion.awaitCalls(4);
        retryAfter(Duration.ofSeconds(1), 4);

        rig.awaitStatus("b", PushStatus.OK);
        assertThat(rig.companion.pushed()).containsExactly("a=1", "a=1", "a=1", "b=1", "b=1");
    }

    @Test
    void theBackoffNeverExceedsThirtySeconds() throws InterruptedException {
        for (int index = 0; index < 7; index++) {
            rig.companion.answerNext(DOWN);
        }
        rig.offer("a", "1");
        rig.companion.awaitCalls(1);
        long[] seconds = {1, 2, 4, 8, 16, 30, 30};
        for (int call = 0; call < seconds.length; call++) {
            retryAfter(Duration.ofSeconds(seconds[call]), call + 1);
        }

        rig.awaitStatus("a", PushStatus.OK);
        assertThat(rig.companion.calls()).hasSize(8);
    }

    @ParameterizedTest
    @ValueSource(longs = {3_600, -3_600})
    void aStepOfTheWallClockDoesNotShortenOrLengthenTheBackoff(long step) {
        rig.companion.answerNext(DOWN);
        rig.offer("a", "1");
        rig.companion.awaitCalls(1);
        rig.clock.jumpTo(rig.clock.instant().plusSeconds(step));

        rig.settle();
        rig.scheduler.advance(Duration.ofMillis(990));
        rig.settle();
        assertThat(rig.companion.calls()).as("990 ms of ticker time is not the second").hasSize(1);
        rig.scheduler.advance(Duration.ofMillis(10));
        rig.companion.awaitCalls(2);

        rig.awaitStatus("a", PushStatus.OK);
    }

    @Test
    void anotherClientErrorParksOnlyThatVariableAndTheNextOneGoesWithNoBackoff() throws InterruptedException {
        try (LogCapture log = new LogCapture()) {
            rig.companion.answerFor("a", new PushResult.Rejected(400));
            rig.pusher.offer(ordered("a", "bad", "b", "1"));
            rig.companion.awaitCalls(1);

            rig.advanceTo(start.plus(SPACING));
            rig.companion.awaitCalls(2);
            rig.awaitStatus("b", PushStatus.OK);

            assertThat(rig.pusher.status("a")).isEqualTo(PushStatus.PARKED);
            assertThat(rig.pusher.report()).containsEntry("reachable", true).containsEntry("parked", 1);
            assertThat(rig.companion.pushed()).containsExactly("a=bad", "b=1");
            assertThat(log.messages()).filteredOn(message -> message.contains("refused a with status 400"))
                .hasSize(1);
        }
    }

    @Test
    void aMissingVariableIsLoggedOnceAcrossResyncsAndRetriedOnlyAtTheResync() {
        try (LogCapture log = new LogCapture()) {
            rig.companion.answerFor("a", new PushResult.Missing());
            rig.offer("a", "1");
            rig.companion.awaitCalls(1);
            rig.awaitStatus("a", PushStatus.MISSING);
            rig.offer("a", "2");
            rig.settle();
            assertThat(rig.companion.calls()).as("no retry before the resync").hasSize(1);
            assertThat(rig.pusher.report()).containsEntry("missing", 1);

            rig.scheduler.advance(Duration.ofSeconds(60));
            rig.companion.awaitCalls(2);
            rig.awaitStatus("a", PushStatus.MISSING);
            rig.companion.answerNormally("a");
            rig.scheduler.advance(Duration.ofSeconds(60));
            rig.companion.awaitCalls(3);
            rig.awaitStatus("a", PushStatus.OK);

            assertThat(rig.companion.pushed()).containsExactly("a=1", "a=2", "a=2");
            assertThat(log.messages()).filteredOn(message -> message.contains("no custom variable a"))
                .hasSize(1);
        }
    }

    @Test
    void theResyncSendsEveryVariableAgainFromTheLatestValuesInTheOrderTheyWereFirstOffered()
            throws InterruptedException {
        rig.pusher.offer(ordered("a", "1", "b", "2"));
        rig.companion.awaitCalls(1);
        rig.advanceTo(start.plus(SPACING));
        rig.companion.awaitCalls(2);
        rig.awaitStatus("b", PushStatus.OK);

        rig.scheduler.advance(Duration.ofSeconds(59));
        rig.settle();
        assertThat(rig.companion.calls()).as("not before the period").hasSize(2);
        rig.scheduler.advance(Duration.ofSeconds(1));
        rig.companion.awaitCalls(3);
        Instant third = rig.clock.instant();
        rig.advanceTo(third.plus(SPACING));
        rig.companion.awaitCalls(4);

        assertThat(rig.companion.pushed()).containsExactly("a=1", "b=2", "a=1", "b=2");
    }

    @ParameterizedTest
    @ValueSource(longs = {3_600, -3_600})
    void aStepOfTheWallClockDoesNotMoveTheResync(long step) {
        rig.offer("a", "1");
        rig.companion.awaitCalls(1);
        rig.awaitStatus("a", PushStatus.OK);
        rig.clock.jumpTo(rig.clock.instant().plusSeconds(step));

        rig.settle();
        rig.scheduler.advance(Duration.ofSeconds(59));
        rig.settle();
        assertThat(rig.companion.calls()).as("59 s of ticker time is not the period").hasSize(1);
        rig.scheduler.advance(Duration.ofSeconds(1));
        rig.companion.awaitCalls(2);

        assertThat(rig.companion.pushed()).containsExactly("a=1", "a=1");
    }

    @Test
    void anOfferWithAnUnknownNameTakesNothingAtAll() {
        assertThatThrownBy(() -> rig.pusher.offer(ordered("a", "1", "zzz", "secret value")))
            .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("secret value");

        assertThat(rig.pusher.status("a")).isEqualTo(PushStatus.UNPUSHED);
    }

    @Test
    void startingTwiceFails() {
        assertThatThrownBy(rig.pusher::start).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theReportCountsWhatIsWaiting() {
        try (PusherRig held = new PusherRig().started()) {
            Gate gate = held.companion.hold(1);
            held.pusher.offer(ordered("a", "1", "b", "1"));
            try {
                gate.awaitArrived();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            assertThat(held.pusher.report()).containsExactly(Map.entry("reachable", true),
                Map.entry("pending", 1), Map.entry("missing", 0), Map.entry("parked", 0));
            gate.release();
        }
    }

    @Test
    void anApiThatThrowsIsCompanionBeingDownAndNeverLeaksItsMessage() {
        try (LogCapture log = new LogCapture();
            PusherRig throwing = new PusherRig(PusherSettings.defaults(Duration.ofSeconds(60)),
                (name, value, deadline) -> {
                    throw new IllegalStateException("secret value " + value);
                }).started()) {
            throwing.offer("a", "1");
            Eventually.await("the failed push to be seen", () -> !throwing.pusher.report().get("reachable")
                .equals(true));

            assertThat(throwing.pusher.status("a")).isEqualTo(PushStatus.PENDING);
            assertThat(throwing.pusher.running()).isTrue();
            assertThat(log.everything()).isNotEmpty().noneMatch(line -> line.contains("secret"));
            assertThat(log.messages()).anyMatch(message -> message.contains("IllegalStateException"));
        }
    }

    @Test
    void anInterruptLeftByTheApiStopsTheWorkerAndNothingSwallowsIt() {
        try (PusherRig interrupting = new PusherRig(PusherSettings.defaults(Duration.ofSeconds(60)),
            (name, value, deadline) -> {
                Thread.currentThread().interrupt();
                return new PushResult.Down("interrupted");
            }).started()) {
            interrupting.offer("a", "1");

            Eventually.await("the worker to stop", () -> !interrupting.pusher.running());

            assertThat(interrupting.liveness.evaluate().healthy()).as("a stop is not a failure").isTrue();
        }
    }

    @Test
    void aWorkerThatDiesOfAnErrorFailsItsLivenessCheck() {
        try (LogCapture log = new LogCapture();
            PusherRig dying = new PusherRig(PusherSettings.defaults(Duration.ofSeconds(60)),
                (name, value, deadline) -> {
                    throw new LinkageError("gone");
                }).started()) {
            assertThat(dying.liveness.evaluate().healthy()).isTrue();
            dying.offer("a", "1");

            Eventually.await("the liveness check to fail", () -> !dying.liveness.evaluate().healthy());

            assertThat(dying.liveness.evaluate().checks()).containsKey("deck-companion");
            assertThat(log.events()).filteredOn(event -> event.getLevel() == Level.ERROR).hasSize(1);
        }
    }

    @Test
    void theLivenessCheckPassesBeforeStartAndWhileRunning() {
        PusherRig unstarted = new PusherRig();

        assertThat(unstarted.liveness.evaluate().healthy()).isTrue();
        assertThat(rig.liveness.evaluate().healthy()).isTrue();
        assertThat(rig.liveness.evaluate().checks()).containsOnlyKeys("deck-companion");
    }

    @Test
    void theWorkerIsADaemonThreadNamedForItsJob() {
        rig.offer("a", "1");
        rig.companion.awaitCalls(1);

        Thread worker = Thread.getAllStackTraces().keySet().stream()
            .filter(thread -> thread.getName().equals("deck-companion")).findFirst().orElseThrow();

        assertThat(worker.isDaemon()).isTrue();
    }

    @Test
    void noLogLineCarriesAValueAtAnyLevel() throws InterruptedException {
        try (LogCapture log = new LogCapture()) {
            rig.companion.answerFor("a", new PushResult.Missing());
            rig.companion.answerFor("b", new PushResult.Rejected(400));
            rig.pusher.offer(ordered("a", "secret one", "b", "secret two", "c", "secret three"));
            rig.companion.awaitCalls(1);
            rig.advanceTo(start.plus(SPACING));
            rig.companion.awaitCalls(2);
            rig.advanceTo(start.plus(SPACING).plus(SPACING));
            rig.companion.awaitCalls(3);
            rig.awaitStatus("c", PushStatus.OK);

            assertThat(log.everything()).isNotEmpty().noneMatch(line -> line.contains("secret"));
            assertThat(log.messages()).anyMatch(message -> message.startsWith("pushed c 200"));
        }
    }
}
