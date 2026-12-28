package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;

import ch.qos.logback.classic.Level;
import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.client.testing.FakeEventServer;
import org.gregochr.home.platform.client.testing.FakeEventServer.Connection;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Backoff, reset, and how each answer or failure to open is waited out, on manual time. */
class StreamBackoffTest {

    private static final String RUN = "run1";
    private static final String SNAPSHOT = Envelopes.frame(RUN, 1, Envelopes.snapshot("hue", RUN, 1,
        Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null")));

    private final CountDownLatch release = new CountDownLatch(1);
    private FollowerRig rig;

    private FollowerRig start() throws Exception {
        rig = FollowerRig.hue();
        rig.loop.start();
        return rig;
    }

    private static Duration seconds(long count) {
        return Duration.ofSeconds(count);
    }

    @AfterEach
    void stop() throws Exception {
        release.countDown();
        if (rig != null) {
            rig.close();
        }
    }

    @Test
    void theBackoffDoublesFromOneSecond() throws Exception {
        rig = FollowerRig.hue();
        rig.server.script(FakeEventServer.status(500, null), FakeEventServer.status(500, null),
            FakeEventServer.status(500, null), FakeEventServer.status(500, null));
        rig.loop.start();

        for (long wait : new long[] {1, 2, 4, 8}) {
            rig.reconnect(seconds(wait));
        }

        assertThat(rig.server.awaitRequest(5)).isNotNull();
    }

    @Test
    void theBackoffStopsDoublingAtThirtySeconds() throws Exception {
        rig = FollowerRig.hue();
        for (int index = 0; index < 8; index++) {
            rig.server.script(FakeEventServer.status(500, null));
        }
        rig.loop.start();

        for (long wait : new long[] {1, 2, 4, 8, 16, 30, 30}) {
            rig.reconnect(seconds(wait));
        }

        assertThat(rig.server.awaitRequest(8)).isNotNull();
    }

    @Test
    void aConnectionCaughtUpForSixtySecondsResetsTheBackoff() throws Exception {
        rig = FollowerRig.hue();
        rig.server.script(FakeEventServer.status(500, null), FakeEventServer.status(500, null));
        rig.loop.start();
        rig.reconnect(seconds(1));
        rig.reconnect(seconds(2));
        Connection connection = rig.server.awaitConnection(1);
        connection.send(SNAPSHOT);
        rig.awaitAnnouncements(1);

        keepAliveFor(connection, 60);
        connection.end();

        rig.reconnect(seconds(1));
        assertThat(rig.server.awaitRequest(4)).isNotNull();
    }

    @Test
    void aConnectionCaughtUpForFiftyNineSecondsDoesNotReset() throws Exception {
        rig = FollowerRig.hue();
        rig.server.script(FakeEventServer.status(500, null), FakeEventServer.status(500, null));
        rig.loop.start();
        rig.reconnect(seconds(1));
        rig.reconnect(seconds(2));
        Connection connection = rig.server.awaitConnection(1);
        connection.send(SNAPSHOT);
        rig.awaitAnnouncements(1);

        keepAliveFor(connection, 59);
        connection.end();

        rig.reconnect(seconds(4));
        assertThat(rig.server.awaitRequest(4)).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"malformed", "oversized", "epoch"})
    void aLongHealthyConnectionThatEndsInAProtocolErrorStillWaitsTheNextBackoffStep(String error) throws Exception {
        rig = FollowerRig.of(FollowerRig.settings(Duration.ofMillis(300), 4_096L));
        rig.server.script(FakeEventServer.status(500, null), FakeEventServer.status(500, null));
        rig.loop.start();
        rig.reconnect(seconds(1));
        rig.reconnect(seconds(2));
        Connection connection = rig.server.awaitConnection(1);
        connection.send(SNAPSHOT);
        rig.awaitAnnouncements(1);
        keepAliveFor(connection, 60);

        connection.send(switch (error) {
            case "malformed" -> "data: this is not json\n\n";
            case "oversized" -> "data: " + "x".repeat(5_000) + "\n\n";
            default -> Envelopes.frame(RUN, 2, Envelopes.state("hue", "run2", 2, "rooms/lounge", Envelopes.HUE_DARK,
                "null"));
        });

        // A reset would have waited one second; a protocol error carries on from the third step.
        rig.reconnect(seconds(4));
        assertThat(rig.server.awaitRequest(4)).isNotNull();
        assertThat(rig.loop.protocolErrors()).isEqualTo(1);
    }

    /** Moves the clock on in 30-second steps, with a heartbeat each time so the idle timeout never fires. */
    private void keepAliveFor(Connection connection, long total) throws InterruptedException {
        // The idle watch is scheduled by the loop thread just after the headers: move the clock only once it exists,
        // or a task added mid-advance can land behind the clock (ManualScheduler's advance is not atomic).
        FollowerRig.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
        long done = 0;
        while (done < total) {
            long step = Math.min(30, total - done);
            rig.scheduler.advance(seconds(step));
            done += step;
            connection.send(": heartbeat\n\n");
            FollowerRig.until("the heartbeat to count", () -> rig.freshness.activityAge().isZero());
        }
    }

    @Test
    void aBadPayloadAfterAnOpeningNeverResetsTheBackoff() throws Exception {
        start();
        long[] waits = {1, 2, 4};
        for (int index = 0; index < waits.length; index++) {
            Connection connection = rig.server.awaitConnection(index + 1);
            connection.send(SNAPSHOT);
            rig.awaitAnnouncements(1);
            connection.send("data: this is not json\n\n");
            rig.reconnect(seconds(waits[index]));
        }

        assertThat(rig.server.awaitRequest(4)).isNotNull();
        assertThat(rig.loop.protocolErrors()).isEqualTo(3);
    }

    @Test
    void aRetryAfterLargerThanTheBackoffWinsAndIsCappedAtThirtySeconds() throws Exception {
        rig = FollowerRig.hue();
        rig.server.script(FakeEventServer.status(503, "10"), FakeEventServer.status(503, "99"),
            FakeEventServer.status(503, "1"), FakeEventServer.status(503, "Wed, 21 Oct 2026 07:28:00 GMT"));
        rig.loop.start();

        rig.reconnect(seconds(10));
        rig.reconnect(seconds(30));
        rig.reconnect(seconds(4));
        rig.reconnect(seconds(8));

        assertThat(rig.server.awaitRequest(5)).isNotNull();
    }

    @Test
    void aForbiddenAnswerBacksOffAtTheMaximumAndLogsErrorOnce() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig = FollowerRig.hue();
            rig.server.script(FakeEventServer.status(403, null), FakeEventServer.status(403, null));
            rig.loop.start();
            rig.reconnect(seconds(30));
            rig.reconnect(seconds(30));
            rig.server.awaitRequest(3);

            assertThat(log.events()).filteredOn(event -> event.getLevel() == Level.ERROR).hasSize(1);
            assertThat(log.messages()).anyMatch(message -> message.contains("home.allowed-hosts"));
        }
    }

    @Test
    void theFirstFailureAfterASuccessIsWarnedAndRepeatsAreDebug() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig = FollowerRig.hue();
            rig.server.script(FakeEventServer.status(502, null), FakeEventServer.status(502, null));
            rig.loop.start();
            rig.reconnect(seconds(1));
            rig.reconnect(seconds(2));
            rig.server.awaitRequest(3);

            assertThat(log.events()).filteredOn(event -> event.getLevel() == Level.WARN
                && event.getFormattedMessage().contains("status-502")).hasSize(1);
            assertThat(log.events()).filteredOn(event -> event.getLevel() == Level.DEBUG
                && event.getFormattedMessage().contains("status-502")).hasSize(1);
        }
    }

    @Test
    void anAnswerThatIsNotAnEventStreamBacksOff() throws Exception {
        rig = FollowerRig.hue();
        rig.server.script(FakeEventServer.notAStream());
        rig.loop.start();

        rig.reconnect(seconds(1));

        assertThat(rig.server.awaitRequest(2)).isNotNull();
        assertThat(rig.loop.openConnections()).isNotNegative();
    }

    @Test
    void aConnectionResetBeforeAnyAnswerBacksOff() throws Exception {
        rig = FollowerRig.hue();
        // the JDK client may retry a reset GET itself, so each attempt may use more than one reset
        for (int index = 0; index < 12; index++) {
            rig.server.script(FakeEventServer.reset());
        }
        rig.loop.start();

        rig.reconnect(seconds(1));
        rig.reconnect(seconds(2));
        rig.waiter.awaitUntilRecorded(rig.clock.instant().plus(seconds(4)));

        assertThat(rig.server.requests().size()).as("each attempt failed, and none opened a stream")
            .isGreaterThanOrEqualTo(3);
        assertThat(rig.loop.openConnections()).isZero();
    }

    @Test
    void headersHeldPastTheTimeoutBackOff() throws Exception {
        rig = FollowerRig.hueShortHeaders();
        rig.server.script(rig.server.holdHeaders(release));
        rig.loop.start();

        rig.waiter.awaitUntilRecorded(rig.clock.instant().plus(seconds(1)));
        assertThat(rig.loop.openConnections()).as("a held-up open is never counted as a connection").isZero();
        rig.scheduler.advance(seconds(1));

        assertThat(rig.server.awaitRequest(2)).isNotNull();
    }

    @Test
    void aResetMidStreamBacksOffAndResumes() throws Exception {
        start();
        Connection connection = rig.server.awaitConnection(1);
        connection.send(SNAPSHOT);
        rig.awaitAnnouncements(1);

        connection.reset();
        rig.reconnect(seconds(1));

        assertThat(rig.server.awaitRequest(2).headers()).containsEntry("last-event-id", RUN + "-1");
    }

    @Test
    void atMostOneConnectionIsEverOpenAtOnce() throws Exception {
        start();
        Connection first = rig.server.awaitConnection(1);
        FollowerRig.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
        first.send(SNAPSHOT);
        rig.awaitAnnouncements(1);
        assertThat(rig.loop.openConnections()).isEqualTo(1);

        rig.scheduler.advance(seconds(45));
        assertThat(rig.loop.openConnections()).as("while it backs off").isZero();
        rig.reconnect(seconds(1));
        rig.server.awaitConnection(2);

        FollowerRig.until("the second connection to count", () -> rig.loop.openConnections() == 1);
        // This holds because the JDK client closes the first socket as soon as the body subscription is cancelled,
        // and over loopback the server reads that EOF before the second connection is even accepted; the loop's join
        // is what guarantees the cancel came first. On a network with delay the server could briefly see both.
        assertThat(rig.server.peakOpenStreams()).as("the server never held two streams at once").isEqualTo(1);
    }

    @Test
    void aJoinThatTimesOutOpensNoNewConnectionAndRecordsNoProgress() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig = FollowerRig.hue();
            rig.hold = new CountDownLatch(1);
            rig.loop.start();
            Connection first = rig.server.awaitConnection(1);
            // The idle watch is scheduled once the loop has the response headers. Wait for that before the snapshot
            // is sent: the held listener blocks the thread that delivers the body, and the headers' answer may be
            // queued behind it, so with the snapshot sent first the watch might never be scheduled.
            FollowerRig.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
            first.send(SNAPSHOT);
            rig.awaitAnnouncements(1);
            rig.scheduler.advance(seconds(45));
            FollowerRig.until("the join to give up once",
                () -> log.messages().stream().anyMatch(message -> message.contains("did not stop within")));
            int waitsWhenStuck = rig.waiter.entries();
            // A second round of waiting proves the loop is still inside the join, not on its way to a new connection.
            FollowerRig.until("the join to wait a second time",
                () -> log.messages().stream().anyMatch(message -> message.contains("has still not stopped")));
            rig.scheduler.advance(seconds(80));

            assertThat(rig.waiter.entries()).as("the loop has not reached its backoff").isEqualTo(waitsWhenStuck);
            assertThat(rig.server.requests()).as("no second connection while the first is stuck").hasSize(1);
            assertThat(rig.liveness.evaluate().healthy()).as("no progress for over 120 s").isFalse();

            rig.hold.countDown();
            rig.reconnect(seconds(1));
            assertThat(rig.server.awaitRequest(2)).isNotNull();
            FollowerRig.until("progress again", () -> rig.liveness.evaluate().healthy());
        }
    }
    /** A pause is no failure, and one that follows a minute of health leaves the next delay at a second. */
    @Test
    void aPauseAfterAHealthyMinuteStartsTheDelayAgain() throws Exception {
        try (FollowerRig bench = FollowerRig.hue()) {
            bench.loop.start();
            bench.server.awaitConnection(1).end();
            bench.reconnect(Duration.ofSeconds(1));
            bench.server.awaitConnection(2).end();
            bench.reconnect(Duration.ofSeconds(2));
            FakeEventServer.Connection healthy = bench.server.awaitConnection(3);
            healthy.send(Envelopes.frame("run1", 1, Envelopes.snapshot("hue", "run1", 1,
                Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null"))));
            LoopBench.until("the snapshot", () -> !bench.given.isEmpty());
            bench.keepAliveFor(healthy, 60);

            bench.loop.pause();
            LoopBench.until("the loop to park", bench.loop::parked);
            bench.loop.resume();
            bench.server.awaitConnection(4).end();

            bench.reconnect(Duration.ofSeconds(1));
            bench.server.awaitConnection(5);
            assertThat(bench.server.requests()).hasSize(5);
        }
    }

    /** The connection that was paused had no snapshot, so a refusal after it is the same outage, logged once. */
    @Test
    void aPauseOfAConnectionThatNeverCaughtUpDoesNotEndTheOutage() throws Exception {
        try (FollowerRig bench = FollowerRig.hue(); LogCapture log = new LogCapture()) {
            bench.server.script(FakeEventServer.status(503, null), bench.server.stream(),
                FakeEventServer.status(503, null));
            bench.loop.start();
            bench.server.awaitRequest(1);
            bench.reconnect(Duration.ofSeconds(1));
            bench.server.awaitConnection(1);
            bench.loop.pause();
            LoopBench.until("the loop to park", bench.loop::parked);
            bench.loop.resume();
            bench.server.awaitRequest(3);

            bench.reconnect(Duration.ofSeconds(2));
            bench.server.awaitRequest(4);

            assertThat(log.messages()).filteredOn(message -> message.contains("event stream is down")).hasSize(1);
        }
    }
}
