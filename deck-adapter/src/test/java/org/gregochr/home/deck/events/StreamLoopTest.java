package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.platform.client.follow.LinkState;
import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.client.testing.FakeEventServer;
import org.gregochr.home.platform.client.testing.FakeEventServer.Connection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;

/** The stream loop against the fake service: the request, the snapshot, changes, resume and the idle timeout. */
class StreamLoopTest {

    private static final String RUN = "run1";
    private static final String LIT = Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null");
    private static final String HOME = Envelopes.resource("bridge/home", Envelopes.HUE_HOME, "null");

    private StreamRig rig;

    private StreamRig start() throws Exception {
        rig = StreamRig.hue();
        rig.loop.start();
        return rig;
    }

    @AfterEach
    void stop() throws Exception {
        if (rig != null) {
            rig.close();
        }
    }

    private static String snapshot(long seq) {
        return Envelopes.frame(RUN, seq, Envelopes.snapshot("hue", RUN, seq, HOME, LIT));
    }

    private static String dim(long seq, double brightness) {
        return Envelopes.frame(RUN, seq, Envelopes.state("hue", RUN, seq, "rooms/lounge",
            "{\"online\":true,\"on\":true,\"brightness\":" + brightness + "}", "null"));
    }

    private HueGroupView lounge() {
        return (HueGroupView) rig.mirror.view("rooms/lounge").orElseThrow();
    }

    /** Opens the first connection and applies a snapshot of seq 1. */
    private Connection online() throws Exception {
        start();
        Connection connection = rig.server.awaitConnection(1);
        StreamRig.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
        connection.send(snapshot(1));
        rig.awaitAnnouncements(1);
        return connection;
    }

    @Test
    void theRequestAsksForAnEventStreamAsTheAdapterAndNothingElse() throws Exception {
        start();
        FakeEventServer.Request request = rig.server.awaitRequest(1);

        assertThat(request.line()).isEqualTo("GET /v1/events HTTP/1.1");
        assertThat(request.headers()).containsEntry("accept", "text/event-stream")
            .containsEntry("x-client-id", "deck_adapter")
            .doesNotContainKeys("origin", "upgrade", "last-event-id");
    }

    @Test
    void aSnapshotOpensTheMirrorAndMakesTheStreamFresh() throws Exception {
        online();

        assertThat(rig.mirror.views()).containsOnlyKeys("rooms/lounge", "bridge/home");
        assertThat(lounge().reportedBrightness()).isEqualTo(80.0);
        assertThat(rig.mirror.epoch()).isEqualTo(RUN);
        assertThat(rig.announced).containsExactly(ServiceName.HUE);
        assertThat(rig.link()).isEqualTo(LinkState.OK);
        assertThat(rig.loop.openConnections()).isEqualTo(1);
    }

    @Test
    void aStateEventUpdatesOneView() throws Exception {
        Connection connection = online();

        connection.send(dim(2, 35.0));
        rig.awaitAnnouncements(1);

        assertThat(lounge().reportedBrightness()).isEqualTo(35.0);
        assertThat(rig.mirror.view("bridge/home")).contains(new HueHomeView(true));
    }

    @Test
    void reconnectingAfterTheServerClosesSendsTheLastEventId() throws Exception {
        Connection connection = online();
        connection.send(dim(2, 35.0));
        rig.awaitAnnouncements(1);

        connection.end();
        rig.reconnect(StreamRig.SECOND);

        assertThat(rig.server.awaitRequest(2).headers()).containsEntry("last-event-id", RUN + "-2");
        assertThat(rig.mirror.views()).as("the mirror is kept while disconnected").hasSize(2);
    }

    @Test
    void aReplayIsCaughtUpOnlyAtTheFirstHeartbeat() throws Exception {
        Connection first = online();
        first.end();
        rig.reconnect(StreamRig.SECOND);
        Connection second = rig.server.awaitConnection(2);

        second.send(dim(2, 35.0));
        rig.awaitAnnouncements(1);
        assertThat(rig.link()).as("replayed events are not yet 'caught up'").isEqualTo(LinkState.SYNCING);

        second.send(": heartbeat\n\n");
        StreamRig.until("the heartbeat to count", () -> rig.link() == LinkState.OK);
        assertThat(lounge().reportedBrightness()).isEqualTo(35.0);
    }

    /**
     * The heartbeat is followed by a comment saying the service's time. Comments are nothing but signs of life here,
     * so with the time, without it or with one nobody can read, the stream is caught up and counts as fresh.
     */
    @ParameterizedTest
    @ValueSource(strings = {":heartbeat\n:ts 2027-01-10T08:00:15.000Z\n\n", ":heartbeat\n\n",
        ":heartbeat\n:ts not a time\n\n", ":ts 2027-01-10T08:00:15.000Z\n\n"})
    void aHeartbeatCountsWithAServiceTimeWithoutOneAndWithRubbish(String lines) throws Exception {
        Connection first = online();
        first.end();
        rig.reconnect(StreamRig.SECOND);
        Connection second = rig.server.awaitConnection(2);
        second.send(dim(2, 35.0));
        rig.awaitAnnouncements(1);

        second.send(lines);

        StreamRig.until("the heartbeat to count", () -> rig.link() == LinkState.OK);
        assertThat(rig.freshness.activityAge()).isZero();
        assertThat(rig.loop.protocolErrors()).isZero();
    }

    @Test
    void aResumeAnsweredWithASnapshotReplacesTheMirrorAndDropsWhatLeft() throws Exception {
        Connection first = online();
        first.end();
        rig.reconnect(StreamRig.SECOND);
        Connection second = rig.server.awaitConnection(2);

        second.send(Envelopes.frame(RUN, 9, Envelopes.snapshot("hue", RUN, 9, HOME)));
        rig.awaitAnnouncements(1);

        assertThat(rig.mirror.views()).containsOnlyKeys("bridge/home");
        assertThat(rig.link()).isEqualTo(LinkState.OK);
    }

    @Test
    void aNewEpochsSnapshotAfterARestartReplacesTheMirror() throws Exception {
        Connection first = online();
        first.end();
        rig.reconnect(StreamRig.SECOND);
        Connection second = rig.server.awaitConnection(2);

        second.send(Envelopes.frame("run2", 1, Envelopes.snapshot("hue", "run2", 1,
            Envelopes.resource("rooms/lounge", Envelopes.HUE_DARK, "null"))));
        rig.awaitAnnouncements(1);

        assertThat(rig.mirror.epoch()).isEqualTo("run2");
        assertThat(lounge().reportedOn()).isFalse();
        assertThat(rig.loop.epochChanges()).isEqualTo(1);
    }

    @Test
    void aDuplicateSeqIsSkippedAndAGapIsApplied() throws Exception {
        Connection connection = online();

        connection.send(dim(2, 35.0));
        rig.awaitAnnouncements(1);
        connection.send(dim(2, 99.0));
        connection.send(dim(7, 40.0));
        rig.awaitAnnouncements(1);

        assertThat(lounge().reportedBrightness()).as("seq 2 again was skipped, seq 7 applied").isEqualTo(40.0);
        assertThat(rig.announced).hasSize(3);
    }

    @Test
    void unknownEventTypesAndFieldsAreIgnoredButTheirIdAdvancesTheResume() throws Exception {
        Connection connection = online();

        connection.send(Envelopes.frame(RUN, 2, Envelopes.occurrence("hue", RUN, 2)));
        connection.send(Envelopes.frame(RUN, 3, Envelopes.envelope("something-new", "hue", null, RUN, 3,
            "{\"extra\":[1,2,3]}")));
        connection.send(Envelopes.frame(RUN, 4, Envelopes.state("hue", RUN, 4, "rooms/lounge",
            "{\"online\":true,\"on\":true,\"brightness\":10.0,\"somethingNew\":{\"a\":1}}", "null")));
        rig.awaitAnnouncements(1);
        connection.end();
        rig.reconnect(StreamRig.SECOND);

        assertThat(lounge().reportedBrightness()).isEqualTo(10.0);
        assertThat(rig.server.awaitRequest(2).headers()).containsEntry("last-event-id", RUN + "-4");
    }

    @Test
    void theIdleTimeoutFiresAtFortyFiveSecondsNotFortyFour() throws Exception {
        online();

        rig.scheduler.advance(Duration.ofSeconds(44));
        assertThat(rig.loop.openConnections()).as("still open at 44 s").isEqualTo(1);
        assertThat(rig.server.requests()).hasSize(1);

        rig.scheduler.advance(StreamRig.SECOND);
        rig.reconnect(StreamRig.SECOND);

        assertThat(rig.server.awaitRequest(2).headers()).containsEntry("last-event-id", RUN + "-1");
        assertThat(rig.link()).isIn(LinkState.OFFLINE, LinkState.SYNCING);
    }

    @Test
    void aCommentLineResetsTheIdleClock() throws Exception {
        Connection connection = online();
        rig.scheduler.advance(Duration.ofSeconds(40));

        connection.send(": heartbeat\n\n");
        StreamRig.until("the comment to count as activity",
            () -> rig.freshness.activityAge().isZero());
        rig.scheduler.advance(Duration.ofSeconds(44));

        assertThat(rig.loop.openConnections()).as("44 s after the comment is still inside the limit").isEqualTo(1);
        assertThat(rig.server.requests()).hasSize(1);
    }
}
