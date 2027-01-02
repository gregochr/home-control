package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.client.testing.FakeEventServer.Connection;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** An event the handler can never take: skipped, counted, logged once, and never fetched in a tight loop. */
class StreamSkipTest {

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

    private static String state(long seq) {
        return Envelopes.frame(RUN, seq,
            Envelopes.state("hue", RUN, seq, "rooms/lounge", Envelopes.HUE_DARK, "null"));
    }

    private static Duration seconds(long count) {
        return Duration.ofSeconds(count);
    }

    private void refuse(String type) {
        rig.onEvent = event -> {
            if (type.equals(event.type())) {
                throw new UnusableEvent("never");
            }
        };
    }

    /**
     * What the services really send: each new connection gets a snapshot at the event that was refused, and the next
     * event is refused too.
     */
    @ParameterizedTest
    @ValueSource(strings = {"state", "snapshot"})
    void aStreamWhoseEveryNewEventIsRefusedBacksOffAndSaysSoRarely(String poisoned) throws Exception {
        // A slice longer than the hour, so no open connection's wait can name the moment a later back-off ends at.
        StreamSettings usual = LoopBench.hueSettings();
        rig = FollowerRig.of(new StreamSettings(usual.connectTimeout(), usual.headersTimeout(), usual.joinTimeout(),
            usual.idleTimeout(), usual.idleCheckPeriod(), usual.freshWindow(), usual.backoffInitial(),
            usual.backoffMax(), usual.backoffResetAfter(), Duration.ofHours(5), usual.livenessLimit(),
            usual.maxEventBytes()));
        refuse(poisoned);
        try (LogCapture log = new LogCapture()) {
            rig.loop.start();
            long elapsed = 0;
            long delay = 1;
            int connections = 0;
            while (elapsed < 3_600) {
                Connection connection = rig.server.awaitConnection(++connections);
                connection.send("state".equals(poisoned) ? snapshot(connections) + state(connections + 1)
                    : snapshot(connections));
                // The wait is recorded only if it is exactly this long, so a shorter one fails here.
                rig.reconnect(seconds(delay));
                elapsed += delay;
                delay = Math.min(30, delay * 2);
            }

            assertThat(connections).as("snapshots asked for in an hour").isEqualTo(124);
            rig.server.awaitRequest(125);
            assertThat(rig.loop.skippedEvents()).isEqualTo(124);
            assertThat(rig.loop.protocolErrors()).isZero();
            assertThat(rig.unreadables).hasValue(124);
            assertThat(log.messages()).filteredOn(message -> message.startsWith("The hue stream"))
                .containsExactly("The hue stream skipped an event its handler cannot use: type " + poisoned
                    + ", seq " + ("state".equals(poisoned) ? 2 : 1),
                    "The hue stream has skipped 100 events without recovering");
            assertThat(log.messages()).noneMatch(message -> message.contains("is down"));
        }
    }

    /** Refuses {@code count} events in a row, each on its own connection, at 1, 2, 4 ... seconds. */
    private void skipsInARow(int count) throws Exception {
        refuse("state");
        rig.loop.start();
        for (int connection = 1; connection <= count; connection++) {
            rig.server.awaitConnection(connection).send(snapshot(connection) + state(connection + 1));
            rig.reconnect(seconds(1L << (connection - 1)));
        }
    }

    @Test
    void anUnreadablePayloadBetweenSkipsCarriesTheDelayOn() throws Exception {
        rig = FollowerRig.hue();
        skipsInARow(2);
        rig.server.awaitConnection(3).send(snapshot(3) + "data: this is not json\n\n");
        rig.reconnect(seconds(4));
        rig.server.awaitConnection(4).send(snapshot(4) + state(5));
        rig.reconnect(seconds(8));

        assertThat(rig.server.awaitRequest(5)).isNotNull();
        assertThat(rig.loop.protocolErrors()).isEqualTo(1);
        assertThat(rig.loop.skippedEvents()).isEqualTo(3);
    }

    @Test
    void anOrdinaryEndSoonAfterASkipDoesNotStartTheDelayAgain() throws Exception {
        rig = FollowerRig.hue();
        skipsInARow(3);
        rig.onEvent = event -> { };
        Connection good = rig.server.awaitConnection(4);
        assertThat(rig.server.awaitRequest(4).headers()).doesNotContainKey("last-event-id");
        good.send(snapshot(4) + state(5));
        LoopBench.until("the events after it", () -> rig.seqs().contains(5L));

        good.end();

        rig.reconnect(seconds(8));
        assertThat(rig.server.awaitRequest(5).headers()).containsEntry("last-event-id", "run1-5");
    }

    @Test
    void sixtyGoodSecondsPastTheSkipsStartTheDelayAgainAndSayHowManyWereSkipped() throws Exception {
        rig = FollowerRig.hue();
        try (LogCapture log = new LogCapture()) {
            skipsInARow(3);
            rig.onEvent = event -> { };
            Connection good = rig.server.awaitConnection(4);
            good.send(snapshot(4));
            rig.awaitAnnouncements(4);
            rig.keepAliveFor(good, 60);

            // The heartbeat counts for liveness a moment before the follower has judged the 60 seconds by it.
            LoopBench.until("the recovery to be said",
                () -> log.messages().contains("The hue stream recovered after skipping 3 events"));
            refuse("state");
            good.send(state(9));
            rig.reconnect(seconds(1));
            assertThat(rig.server.awaitRequest(5)).isNotNull();
        }
    }

    @Test
    void fiftyNineGoodSecondsAreNotEnough() throws Exception {
        rig = FollowerRig.hue();
        try (LogCapture log = new LogCapture()) {
            skipsInARow(3);
            rig.onEvent = event -> { };
            Connection good = rig.server.awaitConnection(4);
            good.send(snapshot(4));
            rig.awaitAnnouncements(4);
            rig.keepAliveFor(good, 59);
            refuse("state");
            good.send(state(9));
            rig.reconnect(seconds(8));

            assertThat(rig.server.awaitRequest(5)).isNotNull();
            assertThat(log.messages()).noneMatch(message -> message.contains("recovered"));
        }
    }

    @Test
    void aSingleBadEventAndSixtyGoodSecondsLeaveTheNextOneToStartFromASecond() throws Exception {
        rig = FollowerRig.hue();
        skipsInARow(1);
        rig.onEvent = event -> { };
        Connection good = rig.server.awaitConnection(2);
        good.send(snapshot(2));
        rig.awaitAnnouncements(2);
        rig.keepAliveFor(good, 60);
        refuse("state");
        good.send(state(3));

        rig.reconnect(seconds(1));
        assertThat(rig.server.awaitRequest(3)).isNotNull();
    }

    @Test
    void sixtySecondsCaughtUpShortOfTheSkippedEventDoNotCount() throws Exception {
        rig = FollowerRig.hue();
        skipsInARow(3);
        rig.onEvent = event -> { };
        Connection behind = rig.server.awaitConnection(4);
        behind.send(snapshot(2));
        rig.awaitAnnouncements(4);
        rig.keepAliveFor(behind, 60);

        behind.end();

        rig.reconnect(seconds(8));
        assertThat(rig.server.awaitRequest(5)).isNotNull();
    }

    @Test
    void silenceUntilTheIdleTimeoutIsNotStayingCaughtUp() throws Exception {
        rig = FollowerRig.hue();
        try (LogCapture log = new LogCapture()) {
            skipsInARow(3);
            rig.onEvent = event -> { };
            Connection good = rig.server.awaitConnection(4);
            good.send(snapshot(4));
            rig.awaitAnnouncements(4);
            rig.keepAliveFor(good, 50);

            // Exactly the idle timeout: the loop starts its wait as the connection is ended, so the clock must not
            // move on after that.
            rig.scheduler.advance(seconds(45));
            rig.reconnect(seconds(8));
            refuse("state");
            rig.server.awaitConnection(5).send(snapshot(5) + state(6));
            rig.reconnect(seconds(16));

            assertThat(rig.server.awaitRequest(6)).isNotNull();
            assertThat(log.messages()).filteredOn(message -> message.contains("skipped an event")).hasSize(1);
            assertThat(log.messages()).noneMatch(message -> message.contains("recovered"));
        }
    }

    @Test
    void aConnectionThatEndsAfterSixtyGoodSecondsHasRecovered() throws Exception {
        rig = FollowerRig.hue();
        try (LogCapture log = new LogCapture()) {
            skipsInARow(3);
            rig.onEvent = event -> { };
            Connection good = rig.server.awaitConnection(4);
            good.send(snapshot(4));
            rig.awaitAnnouncements(4);
            rig.keepAliveFor(good, 60);
            LoopBench.until("the recovery to be said",
                () -> log.messages().contains("The hue stream recovered after skipping 3 events"));

            good.end();
            rig.reconnect(seconds(1));
            refuse("state");
            rig.server.awaitConnection(5).send(snapshot(5) + state(6));
            rig.reconnect(seconds(2));

            assertThat(rig.server.awaitRequest(6)).isNotNull();
            assertThat(log.messages()).filteredOn(message -> message.contains("skipped an event")).hasSize(2);
        }
    }

    @Test
    void withNothingBrokenSixtyHealthySecondsAndAnOrdinaryEndStartFromASecond() throws Exception {
        rig = FollowerRig.hue();
        rig.loop.start();
        rig.server.awaitConnection(1).end();
        rig.reconnect(seconds(1));
        rig.server.awaitConnection(2).end();
        rig.reconnect(seconds(2));
        Connection good = rig.server.awaitConnection(3);
        good.send(snapshot(3));
        rig.awaitAnnouncements(1);
        LoopBench.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
        rig.clock.advance(seconds(30));
        rig.clock.advance(seconds(30));

        good.end();

        rig.reconnect(seconds(1));
        assertThat(rig.server.awaitRequest(4)).isNotNull();
    }

    @Test
    void anotherThrowMeansTryAgainFromTheSamePlace() throws Exception {
        rig = FollowerRig.hue();
        AtomicBoolean full = new AtomicBoolean(true);
        rig.onEvent = event -> {
            if (event.seq() == 2 && full.getAndSet(false)) {
                throw new AssertionError("an Error, not an exception");
            }
        };
        rig.loop.start();
        rig.server.awaitConnection(1).send(snapshot(1) + state(2));
        rig.reconnect(seconds(1));

        Connection second = rig.server.awaitConnection(2);
        assertThat(rig.server.awaitRequest(2).headers()).containsEntry("last-event-id", "run1-1");
        second.send(state(2));
        LoopBench.until("it to be given again", () -> rig.seqs().equals(List.of(1L, 2L, 2L)));
        assertThat(rig.loop.skippedEvents()).isZero();
    }

    @Test
    void anUnreadableThatThrowsOnASkipStillEndsInASkip() throws Exception {
        rig = FollowerRig.hue();
        refuse("state");
        rig.onUnreadable = () -> {
            throw new IllegalStateException("no");
        };
        try (LogCapture log = new LogCapture()) {
            rig.loop.start();
            rig.server.awaitConnection(1).send(snapshot(1) + state(2));
            rig.reconnect(seconds(1));

            assertThat(rig.server.awaitRequest(2).headers()).doesNotContainKey("last-event-id");
            assertThat(log.messages()).contains("The hue stream's handler threw IllegalStateException on a skipped "
                + "event").noneMatch(message -> message.contains("is down"));
        }
    }

    @Test
    void anUnreadableThatThrowsOnABadPayloadStillEndsAsAProtocolError() throws Exception {
        rig = FollowerRig.hue();
        rig.onUnreadable = () -> {
            throw new IllegalStateException("no");
        };
        try (LogCapture log = new LogCapture()) {
            rig.loop.start();
            rig.server.awaitConnection(1).send("data: this is not json\n\n");
            rig.reconnect(seconds(1));

            assertThat(rig.server.awaitRequest(2)).isNotNull();
            assertThat(log.messages()).contains("The hue event stream is down: protocol-error");
        }
    }
}
