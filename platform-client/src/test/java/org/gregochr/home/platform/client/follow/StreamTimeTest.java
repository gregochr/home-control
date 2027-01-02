package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Duration;
import java.time.Instant;

import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.client.testing.FakeEventServer.Connection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The time a service says in a {@code :ts} comment, as a handler is given it. */
class StreamTimeTest {

    private static final String RUN = "run1";
    private static final String LOUNGE = Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null");
    private static final String NINE = "2027-01-10T09:00:00.000Z";
    private static final String TEN = "2027-01-10T10:00:00.000Z";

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

    private Connection following() throws Exception {
        rig = FollowerRig.hue();
        rig.loop.start();
        Connection connection = rig.server.awaitConnection(1);
        connection.send(snapshot(1));
        return connection;
    }

    /** Sends the lines and then a marker that says TEN, so that all of them have been handled once it is heard. */
    private void sendAndAwaitTheMarker(Connection connection, String lines) {
        connection.send(lines + ":ts " + TEN + "\n\n");
        LoopBench.until("the marker", () -> rig.heard.contains(Instant.parse(TEN)));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        ":heartbeat\\n:ts 2027-01-10T09:00:00.000Z | 2",
        ": ts 2027-01-10T09:00:00.000Z | 1",
        ":ts 2027-01-10T09:00:00.000Z | 1"})
    void aTimeIsPassedOnAndEveryCommentStillCountsAsAHeartbeat(String lines, int comments) throws Exception {
        Connection connection = following();

        sendAndAwaitTheMarker(connection, lines.replace("\\n", "\n") + "\n\n");

        assertThat(rig.heard).containsExactly(Instant.parse(NINE), Instant.parse(TEN));
        assertThat(rig.heartbeats).hasValue(comments + 1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {":heartbeat", ": heartbeat", ":ts yesterday", ":ts ", ":ts",
        ":tsunami 2027-01-10T09:00:00.000Z",
        ":at 2027-01-10T09:00:00.000Z", ":  ts 2027-01-10T09:00:00.000Z"})
    void anyOtherCommentGivesNoTimeAndIsStillAHeartbeat(String line) throws Exception {
        Connection connection = following();

        sendAndAwaitTheMarker(connection, line + "\n\n");

        assertThat(rig.heard).containsExactly(Instant.parse(TEN));
        assertThat(rig.heartbeats).hasValue(2);
        assertThat(rig.loop.protocolErrors()).isZero();
    }

    @Test
    void twoTimeLinesInARowAreBothPassedOn() throws Exception {
        Connection connection = following();

        sendAndAwaitTheMarker(connection, ":ts " + NINE + "\n:ts 2027-01-10T09:00:00.001Z\n\n");

        assertThat(rig.heard).containsExactly(Instant.parse(NINE), Instant.parse(NINE).plusMillis(1),
            Instant.parse(TEN));
    }

    /** The heartbeat shows that the first read was taken, with the time line's start in it. */
    @Test
    void aTimeLineSplitOverTwoReadsIsReadWhole() throws Exception {
        Connection connection = following();
        connection.send(":heartbeat\n:ts 2027-01-10T09:");
        LoopBench.until("the heartbeat", () -> rig.heartbeats.get() == 1);
        assertThat(rig.heard).isEmpty();

        connection.send("00:00.000Z\n\n");

        LoopBench.until("the time", () -> rig.heard.contains(Instant.parse(NINE)));
    }

    @Test
    void anEventSentAgainIsASignOfLifeWithNoTime() throws Exception {
        Connection connection = following();
        connection.send(Envelopes.frame(RUN, 1,
            Envelopes.state("hue", RUN, 1, "rooms/lounge", Envelopes.HUE_DARK, "null")));

        LoopBench.until("the repeat", () -> rig.heartbeats.get() == 1);

        assertThat(rig.heard).isEmpty();
    }

    /** A connection that resumes from nothing has heard nothing of the service's state until its snapshot. */
    @Test
    void aTimeAheadOfTheFirstSnapshotIsNotPassedOn() throws Exception {
        rig = FollowerRig.hue();
        rig.loop.start();
        Connection connection = rig.server.awaitConnection(1);

        connection.send(":ts " + NINE + "\n\n" + snapshot(1));
        sendAndAwaitTheMarker(connection, "");

        assertThat(rig.heard).containsExactly(Instant.parse(TEN));
    }

    /** What the history asks for: a snapshot far over 1 MiB, with one resource no reader's limits would take. */
    @Test
    void aLargeSnapshotWithOneAbsurdResourceArrivesWholeWhenOnlyHeadersAreRead() throws Exception {
        StreamSettings usual = LoopBench.settings(LoopBench.hueSettings().joinTimeout(), 8 * 1_048_576L);
        rig = FollowerRig.of(usual.withReading(EventReading.HEADER_ONLY));
        rig.loop.start();
        String absurd = "{\"reported\":{\"big\":1e400,\"deep\":" + "[".repeat(100) + "]".repeat(100) + "}}";
        String large = "{\"reported\":{\"title\":\"" + "x".repeat(2 * 1_048_576) + "\"}}";
        String resources = "{\"rooms/odd\":" + absurd + ",\"rooms/large\":" + large + "}";
        Connection connection = rig.server.awaitConnection(1);

        connection.send("id: " + RUN + "-1\ndata: {\"type\":\"snapshot\",\"epoch\":\"" + RUN
            + "\",\"seq\":1,\"data\":{\"resources\":" + resources + "}}\n\n");

        LoopBench.until("the snapshot", () -> !rig.given.isEmpty());
        assertThat(rig.given.get(0).data()).isEqualTo("{\"resources\":" + resources + "}");
    }
    /**
     * The time would say that everything before it had been heard, so it must not follow an event that was not taken,
     * even one sent with it.
     */
    @ParameterizedTest
    @ValueSource(strings = {"skipped", "failed", "unreadable"})
    void aTimeBehindAnEventThatWasNotTakenIsNotPassedOn(String how) throws Exception {
        Connection connection = following();
        rig.onEvent = event -> {
            if ("skipped".equals(how)) {
                throw new UnusableEvent("never");
            }
            if ("failed".equals(how)) {
                throw new IllegalStateException("not now");
            }
        };
        String next = "unreadable".equals(how) ? "data: nonsense\n\n"
            : Envelopes.frame(RUN, 2, Envelopes.state("hue", RUN, 2, "rooms/lounge", Envelopes.HUE_DARK, "null"));

        connection.send(next + ":ts " + NINE + "\n\n");

        LoopBench.until("the connection to end", () -> rig.disconnects.get() == 1);
        assertThat(rig.heard).isEmpty();
    }

    /** A replay is sent ahead of any time that covers it, so a resumed connection needs no event first. */
    @Test
    void aResumedConnectionPassesOnATimeBeforeAnyEvent() throws Exception {
        following().end();
        rig.reconnect(Duration.ofSeconds(1));
        Connection resumed = rig.server.awaitConnection(2);

        resumed.send(":ts " + NINE + "\n\n");

        LoopBench.until("the time", () -> rig.heard.contains(Instant.parse(NINE)));
        assertThat(rig.heard).containsExactly(Instant.parse(NINE));
    }
    /** A handler that only takes events is given everything else to no effect. */
    @Test
    void aHandlerNeedOnlyTakeEvents() {
        StreamHandler bare = event -> StreamHandler.NOTHING;

        assertThatCode(() -> {
            bare.heartbeat();
            bare.heardUpTo(Instant.EPOCH);
            bare.disconnected();
            bare.unreadable();
        }).doesNotThrowAnyException();
    }
}
