package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.client.testing.FakeEventServer.Connection;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Which signs of life count towards a recovery: a heartbeat, or an event that was taken. Bytes that turn out to be no
 * use keep the connection alive and nothing more.
 */
class StreamRecoveryTest {

    private static final String RUN = "run1";
    private static final String LOUNGE = Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null");

    private FollowerRig rig;

    @AfterEach
    void stop() throws Exception {
        if (rig != null) {
            rig.close();
        }
    }

    private static String snapshot(long seq) {
        return Envelopes.frame(RUN, seq, Envelopes.snapshot("hue", RUN, seq, LOUNGE));
    }

    private static String state(String run, long seq) {
        return Envelopes.frame(run, seq,
            Envelopes.state("hue", run, seq, "rooms/lounge", Envelopes.HUE_DARK, "null"));
    }

    /**
     * Two connections that each break the stream, then a third that has its snapshot and a heartbeat 30 s later.
     * The waits so far were 1 s and 2 s, so the next is 4 s unless the third connection is judged to have recovered.
     */
    private Connection brokenTwiceThenHalfAMinuteGood(String broken) throws Exception {
        StreamSettings usual = LoopBench.hueSettings();
        rig = FollowerRig.of(new StreamSettings(usual.connectTimeout(), usual.headersTimeout(), usual.joinTimeout(),
            usual.idleTimeout(), usual.idleCheckPeriod(), usual.freshWindow(), usual.backoffInitial(),
            usual.backoffMax(), usual.backoffResetAfter(), usual.progressSlice(), usual.livenessLimit(), 4_096));
        rig.onEvent = event -> {
            if (event.seq() == 2 || event.seq() == 4) {
                throw new UnusableEvent("never");
            }
        };
        rig.loop.start();
        boolean skipping = "skips".equals(broken);
        for (int i = 1; i <= 2; i++) {
            Connection connection = rig.server.awaitConnection(i);
            connection.send(snapshot(2L * i - 1) + state(skipping ? RUN : "run9", 2L * i));
            rig.reconnect(Duration.ofSeconds(i));
        }
        Connection third = rig.server.awaitConnection(3);
        third.send(snapshot(5));
        LoopBench.until("the idle watch and the snapshot", () -> rig.given.stream().anyMatch(one -> one.seq() == 5)
            && rig.scheduler.pendingTasks() > 0);
        rig.keepAliveFor(third, 30);
        LoopBench.until("the heartbeat", () -> rig.heartbeats.get() == 1);
        return third;
    }

    @ParameterizedTest
    @CsvSource({"protocol errors, unreadable", "protocol errors, too large", "protocol errors, epoch mismatch",
        "protocol errors, unusable", "protocol errors, handler throws", "skips, unreadable", "skips, too large",
        "skips, epoch mismatch", "skips, unusable", "skips, handler throws"})
    void aPayloadThatIsNoUseAtSixtySecondsIsNoRecovery(String broken, String last) throws Exception {
        try (LogCapture log = new LogCapture()) {
            Connection third = brokenTwiceThenHalfAMinuteGood(broken);
            rig.onEvent = event -> {
                if ("unusable".equals(last)) {
                    throw new UnusableEvent("never");
                }
                if ("handler throws".equals(last)) {
                    throw new IllegalStateException("not now");
                }
            };
            rig.scheduler.advance(Duration.ofSeconds(30));

            third.send(switch (last) {
                case "unreadable" -> Envelopes.frame(RUN, 6, "{nope");
                case "too large" -> Envelopes.frame(RUN, 6, "x".repeat(5_000));
                case "epoch mismatch" -> state("run9", 6);
                default -> state(RUN, 6);
            });

            rig.reconnect(Duration.ofSeconds(4));
            rig.server.awaitConnection(4);
            assertThat(rig.server.requests()).hasSize(4);
            assertThat(log.messages()).noneMatch(message -> message.contains("recovered"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"event", "heartbeat", "duplicate"})
    void aGoodSignAtSixtySecondsIsARecovery(String last) throws Exception {
        try (LogCapture log = new LogCapture()) {
            Connection third = brokenTwiceThenHalfAMinuteGood("skips");
            rig.scheduler.advance(Duration.ofSeconds(30));

            third.send(switch (last) {
                case "event" -> state(RUN, 6);
                case "duplicate" -> state(RUN, 5);
                default -> ": heartbeat\n\n";
            });
            LoopBench.until("the recovery to be said",
                () -> log.messages().contains("The hue stream recovered after skipping 2 events"));
            third.end();

            rig.reconnect(Duration.ofSeconds(1));
            rig.server.awaitConnection(4);
            assertThat(rig.server.requests()).hasSize(4);
        }
    }

    @Test
    void aHandlingThatTakesAMinuteDoesNotMakeTheConnectionHealthyByItself() throws Exception {
        Connection third = brokenTwiceThenHalfAMinuteGood("protocol errors");
        rig.onEvent = event -> rig.clock.advance(Duration.ofSeconds(60));

        third.send(state(RUN, 6));
        LoopBench.until("the event to be taken", () -> rig.given.stream().anyMatch(one -> one.seq() == 6));
        third.end();

        rig.reconnect(Duration.ofSeconds(4));
        rig.server.awaitConnection(4);
        assertThat(rig.server.requests()).hasSize(4);
    }
    /** On a resumed connection every comment says it is caught up; the 60 good seconds count from the first. */
    @Test
    void theCommentsOfAResumedConnectionDoNotPutItsRecoveryBack() throws Exception {
        rig = FollowerRig.hue();
        rig.loop.start();
        rig.server.awaitConnection(1).send(snapshot(1) + state("run9", 2));
        rig.reconnect(Duration.ofSeconds(1));
        Connection second = rig.server.awaitConnection(2);
        second.send(snapshot(3));
        LoopBench.until("the snapshot", () -> rig.given.size() == 2);
        second.end();
        rig.reconnect(Duration.ofSeconds(2));
        Connection resumed = rig.server.awaitConnection(3);
        resumed.send(": heartbeat\n\n");
        LoopBench.until("the first comment", () -> rig.heartbeats.get() == 1);

        rig.keepAliveFor(resumed, 90);
        resumed.end();

        rig.reconnect(Duration.ofSeconds(1));
        rig.server.awaitConnection(4);
        assertThat(rig.server.requests()).hasSize(4);
    }
}
