package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.client.testing.FakeEventServer;
import org.gregochr.home.platform.client.testing.FakeEventServer.Connection;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The one INFO line that says a stream logged as down is back (H6a, D15): once per outage, never at first connect. */
class StreamBackLogTest {

    private static final String RUN = "run1";
    private static final String LOUNGE = Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null");
    private static final String SNAPSHOT = Envelopes.frame(RUN, 1, Envelopes.snapshot("hue", RUN, 1, LOUNGE));

    private FollowerRig rig;

    @AfterEach
    void stop() throws Exception {
        if (rig != null) {
            rig.close();
        }
    }

    private static List<ILoggingEvent> backLines(LogCapture log) {
        return log.events().stream()
            .filter(event -> event.getFormattedMessage().contains("The hue event stream is back")).toList();
    }

    private static long outages(LogCapture log) {
        return log.events().stream().filter(event -> event.getLevel() == Level.WARN
            && event.getFormattedMessage().contains("The hue event stream is down")).count();
    }

    private static String dim() {
        return Envelopes.frame(RUN, 2, Envelopes.state("hue", RUN, 2, "rooms/lounge",
            "{\"online\":true,\"on\":true,\"brightness\":35.0}", "null"));
    }

    @Test
    void theFirstConnectLogsNoBackLine() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig = FollowerRig.hue();
            rig.loop.start();
            Connection connection = rig.server.awaitConnection(1);
            FollowerRig.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
            connection.send(SNAPSHOT);
            FollowerRig.until("the stream to be fresh", () -> rig.link() == LinkState.OK);
            connection.send(dim());
            rig.awaitAnnouncements(1);

            assertThat(backLines(log)).isEmpty();
        }
    }

    @Test
    void anOutageEndsWithOneInfoLineThatNamesTheServiceAndNothingElse() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig = FollowerRig.hue();
            rig.server.script(FakeEventServer.status(500, null), FakeEventServer.status(500, null));
            rig.loop.start();
            FollowerRig.until("the outage to be logged", () -> outages(log) == 1);
            rig.reconnect(FollowerRig.SECOND);
            rig.reconnect(Duration.ofSeconds(2));
            Connection connection = rig.server.awaitConnection(1);
            FollowerRig.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
            assertThat(backLines(log)).as("not back before the snapshot").isEmpty();

            connection.send(SNAPSHOT);
            FollowerRig.until("the stream to be fresh", () -> rig.link() == LinkState.OK);
            connection.send(": heartbeat\n\n");
            connection.send(dim());
            rig.awaitAnnouncements(1);

            assertThat(backLines(log)).hasSize(1);
            ILoggingEvent back = backLines(log).get(0);
            assertThat(back.getLevel()).isEqualTo(Level.INFO);
            assertThat(back.getFormattedMessage()).isEqualTo("The hue event stream is back: it has its snapshot");
        }
    }

    @Test
    void eachOutageGetsItsOwnBackLine() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig = FollowerRig.hue();
            rig.server.script(FakeEventServer.status(500, null));
            rig.loop.start();
            FollowerRig.until("the first outage", () -> outages(log) == 1);
            rig.reconnect(FollowerRig.SECOND);
            Connection first = rig.server.awaitConnection(1);
            FollowerRig.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
            first.send(SNAPSHOT);
            FollowerRig.until("the first back line", () -> backLines(log).size() == 1);

            first.end();
            FollowerRig.until("the second outage", () -> outages(log) == 2);
            rig.reconnect(Duration.ofSeconds(2));
            Connection second = rig.server.awaitConnection(2);
            second.send(": heartbeat\n\n");
            FollowerRig.until("the second back line", () -> backLines(log).size() == 2);

            assertThat(backLines(log)).extracting(ILoggingEvent::getLevel).containsOnly(Level.INFO);
        }
    }

    @Test
    void aStreamRefusedForItsHostIsBackOnceTheHostIsFixed() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig = FollowerRig.hue();
            rig.server.script(FakeEventServer.status(403, null));
            rig.loop.start();
            FollowerRig.until("the refusal to be logged", () -> log.events().stream()
                .anyMatch(event -> event.getLevel() == Level.ERROR));
            assertThat(backLines(log)).isEmpty();
            rig.reconnect(Duration.ofSeconds(30));
            Connection connection = rig.server.awaitConnection(1);
            FollowerRig.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);

            connection.send(SNAPSHOT);
            FollowerRig.until("the stream to be fresh", () -> rig.link() == LinkState.OK);
            connection.send(dim());
            rig.awaitAnnouncements(1);

            assertThat(backLines(log)).hasSize(1);
        }
    }
}
