package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.deck.testing.Envelopes;
import org.gregochr.home.deck.testing.FakeEventServer.Connection;
import org.gregochr.home.deck.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Protocol errors and unreadable payloads: each drops the connection and its Last-Event-ID, never loops hot. */
class StreamProtocolTest {

    private static final String RUN = "run1";
    private static final String LOUNGE = Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null");

    private StreamRig rig;

    @AfterEach
    void stop() throws Exception {
        if (rig != null) {
            rig.close();
        }
    }

    private static String snapshot() {
        return Envelopes.frame(RUN, 1, Envelopes.snapshot("hue", RUN, 1, LOUNGE));
    }

    private Connection online(StreamRig started) throws Exception {
        rig = started;
        rig.loop.start();
        Connection connection = rig.server.awaitConnection(1);
        connection.send(snapshot());
        rig.awaitAnnouncements(1);
        return connection;
    }

    @Test
    void aStreamThatOpensWithoutAResumeButNotWithASnapshotIsAProtocolError() throws Exception {
        rig = StreamRig.hue();
        rig.loop.start();
        Connection connection = rig.server.awaitConnection(1);

        connection.send(Envelopes.frame(RUN, 5, Envelopes.state("hue", RUN, 5, "rooms/lounge", Envelopes.HUE_LIT,
            "null")));
        rig.reconnect(StreamRig.SECOND);

        assertThat(rig.server.awaitRequest(2).headers()).doesNotContainKey("last-event-id");
        assertThat(rig.mirror.views()).isEmpty();
        assertThat(rig.loop.protocolErrors()).isEqualTo(1);
    }

    @Test
    void aNonSnapshotWithAnotherEpochOnAResumedStreamIsAProtocolError() throws Exception {
        Connection first = online(StreamRig.hue());
        first.end();
        rig.reconnect(StreamRig.SECOND);
        Connection second = rig.server.awaitConnection(2);
        assertThat(rig.server.awaitRequest(2).headers()).containsEntry("last-event-id", RUN + "-1");

        second.send(Envelopes.frame("run2", 2, Envelopes.state("hue", "run2", 2, "rooms/lounge",
            Envelopes.HUE_DARK, "null")));
        rig.reconnect(Duration.ofSeconds(2));

        assertThat(rig.server.awaitRequest(3).headers()).doesNotContainKey("last-event-id");
        assertThat(rig.mirror.epoch()).as("the mirror was not touched").isEqualTo(RUN);
        assertThat(((HueGroupView) rig.mirror.view("rooms/lounge").orElseThrow()).reportedOn()).isTrue();
    }

    @Test
    void aMalformedPayloadForcesAFreshSnapshotAfterTheNextBackoffStep() throws Exception {
        try (LogCapture log = new LogCapture()) {
            Connection connection = online(StreamRig.hue());

            connection.send("id: run1-2\ndata: {\"type\":\"state\",\n\n");
            rig.reconnect(StreamRig.SECOND);

            assertThat(rig.server.awaitRequest(2).headers()).doesNotContainKey("last-event-id");
            assertThat(log.messages()).anyMatch(message -> message.contains("could not be read"));
            assertThat(log.everything()).noneMatch(text -> text.contains("\"type\":\"state\""));
        }
    }

    @Test
    void aPayloadWithoutASeqOrEpochIsAProtocolError() throws Exception {
        Connection connection = online(StreamRig.hue());

        connection.send("id: run1-2\ndata: {\"type\":\"state\",\"resource\":\"rooms/lounge\",\"epoch\":\"run1\"}\n\n");
        rig.reconnect(StreamRig.SECOND);

        assertThat(rig.server.awaitRequest(2).headers()).doesNotContainKey("last-event-id");
    }

    @Test
    void anOversizedPayloadForcesAFreshSnapshotAndLogsOnlyItsSize() throws Exception {
        try (LogCapture log = new LogCapture()) {
            Connection connection = online(new StreamRig(ServiceName.HUE,
                StreamRig.settings(Duration.ofMillis(300), 4_096L, 1_000)));

            connection.send("id: run1-2\ndata: " + "x".repeat(8_000) + "\n\n");
            rig.reconnect(StreamRig.SECOND);

            assertThat(rig.server.awaitRequest(2).headers()).doesNotContainKey("last-event-id");
            assertThat(log.messages()).anyMatch(message -> message.contains("over the size limit"));
            assertThat(log.everything()).noneMatch(text -> text.contains("xxxxxxxx"));
        }
    }

    @Test
    void anEventFromAnOldConnectionNeverReachesTheMirror() throws Exception {
        Connection first = online(StreamRig.hue());
        first.end();
        rig.reconnect(StreamRig.SECOND);
        Connection second = rig.server.awaitConnection(2);

        first.send(Envelopes.frame(RUN, 2, Envelopes.state("hue", RUN, 2, "rooms/lounge", Envelopes.HUE_DARK,
            "null")));
        second.send(Envelopes.frame(RUN, 3, Envelopes.state("hue", RUN, 3, "rooms/lounge",
            "{\"online\":true,\"on\":true,\"brightness\":11.0}", "null")));
        rig.awaitAnnouncements(1);

        assertThat(((HueGroupView) rig.mirror.view("rooms/lounge").orElseThrow()).reportedBrightness())
            .isEqualTo(11.0);
        assertThat(rig.announced).hasSize(2);
    }
}
