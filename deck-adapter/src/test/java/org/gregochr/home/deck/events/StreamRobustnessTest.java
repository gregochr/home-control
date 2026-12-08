package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.deck.testing.Envelopes;
import org.gregochr.home.deck.testing.Envelopes.Cmd;
import org.gregochr.home.deck.testing.FakeEventServer.Connection;
import org.gregochr.home.deck.testing.LogCapture;
import org.gregochr.home.platform.core.testing.BlockingWaiter;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Waiter;
import ch.qos.logback.classic.Level;
import org.gregochr.home.deck.testing.FakeEventServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What the stream does with payloads and connections that go wrong or end: numbers the reader cannot hold, a
 * connection ended while its closing is held up, a page that only looks like a stream, an idle connection that must
 * really close, waiters that never time out, and what is never logged.
 */
class StreamRobustnessTest {

    private static final String RUN = "run1";
    private static final String LOUNGE = Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null");

    private StreamRig rig;

    @AfterEach
    void stop() throws Exception {
        if (rig != null) {
            rig.close();
        }
    }

    private static Duration seconds(long count) {
        return Duration.ofSeconds(count);
    }

    private static String hueSnapshot() {
        return Envelopes.frame(RUN, 1, Envelopes.snapshot("hue", RUN, 1, LOUNGE));
    }

    private Connection online(StreamRig started) throws Exception {
        rig = started;
        rig.loop.start();
        Connection connection = rig.server.awaitConnection(1);
        StreamRig.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
        connection.send(hueSnapshot());
        rig.awaitAnnouncements(1);
        return connection;
    }

    private static String roomWithVolume(String volume) {
        return "{\"online\":true,\"playback\":\"PLAYING\",\"volume\":" + volume + "}";
    }

    private SonosRoomView sonosLounge() {
        return (SonosRoomView) rig.mirror.view("rooms/lounge").orElseThrow();
    }

    @Test
    void aVolumeTheReaderCannotHoldMakesThatViewUnknownAndNeverEndsTheStream() throws Exception {
        rig = StreamRig.sonos();
        rig.loop.start();
        Connection connection = rig.server.awaitConnection(1);
        connection.send(Envelopes.frame(RUN, 1, Envelopes.snapshot("sonos", RUN, 1,
            Envelopes.resource("rooms/lounge", roomWithVolume("3000000000"), "null"))));
        rig.awaitAnnouncements(1);
        assertThat(sonosLounge().reportedVolume()).isNull();
        assertThat(sonosLounge().playback()).isEqualTo("PLAYING");

        connection.send(Envelopes.frame(RUN, 2, Envelopes.state("sonos", RUN, 2, "rooms/lounge",
            roomWithVolume("3.7"), "{\"volume\":{\"volume\":1e400}}")));
        rig.awaitAnnouncements(1);
        assertThat(sonosLounge().reportedVolume()).isNull();
        assertThat(sonosLounge().desiredVolume()).isNull();

        connection.send(Envelopes.frame(RUN, 3, Envelopes.state("sonos", RUN, 3, "rooms/lounge",
            roomWithVolume("30"), "null")));
        rig.awaitAnnouncements(1);
        assertThat(sonosLounge().reportedVolume()).isEqualTo(30);
        assertThat(rig.loop.protocolErrors()).isZero();
        assertThat(rig.loop.openConnections()).isEqualTo(1);
        assertThat(rig.server.requests()).hasSize(1);
    }

    @Test
    void aSequenceBeyondTheLongRangeIsAProtocolErrorAndTheStreamStartsAgainFromASnapshot() throws Exception {
        Connection first = online(StreamRig.hue());
        first.send("id: run1-2\ndata: {\"type\":\"occurrence\",\"service\":\"hue\",\"seq\":9223372036854775808,"
            + "\"epoch\":\"run1\",\"data\":{}}\n\n");

        rig.reconnect(StreamRig.SECOND);

        assertThat(rig.server.awaitRequest(2).headers()).doesNotContainKey("last-event-id");
        assertThat(rig.loop.protocolErrors()).isEqualTo(1);
    }

    @Test
    void everyConnectionAndReconnectSaysWhoItIs() throws Exception {
        Connection first = online(StreamRig.hue());
        first.end();
        rig.reconnect(StreamRig.SECOND);

        assertThat(rig.server.awaitRequest(1).headers()).containsEntry("x-client-id", "deck_adapter")
            .doesNotContainKey("last-event-id");
        assertThat(rig.server.awaitRequest(2).headers()).containsEntry("x-client-id", "deck_adapter")
            .containsEntry("last-event-id", RUN + "-1");
    }

    @Test
    void aSlowEndOfTheOldConnectionNeitherLetsTheNewOneOpenNorMarksItOffline() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean armed = new AtomicBoolean(true);
        Runnable stall = () -> {
            if (armed.compareAndSet(true, false)) {
                entered.countDown();
                try {
                    release.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        Thread advancing = null;
        try (LogCapture log = new LogCapture()) {
            Connection first = online(new StreamRig(ServiceName.HUE,
                StreamRig.settings(Duration.ofMillis(300), 1_048_576L, 1_000), uri -> uri, null, stall));
            advancing = new Thread(() -> rig.scheduler.advance(seconds(45)), "advancing");
            advancing.start();
            assertThat(entered.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();

            StreamRig.until("the loop to wait for the old connection's end", () -> log.messages().stream()
                .anyMatch(message -> message.contains("did not stop within")));
            assertThat(rig.server.requests()).as("no new connection while the old one is closing").hasSize(1);
            assertThat(rig.loop.openConnections()).as("the old one still counts").isEqualTo(1);

            release.countDown();
            advancing.join();
            first.awaitClientGone();
            rig.reconnect(StreamRig.SECOND);
            Connection second = rig.server.awaitConnection(2);
            second.send(": heartbeat\n\n");

            StreamRig.until("the new connection to be caught up", () -> rig.link() == LinkState.OK);
            assertThat(rig.loop.openConnections()).isEqualTo(1);
            assertThat(rig.server.peakOpenStreams()).isEqualTo(1);
        } finally {
            release.countDown();
            if (advancing != null) {
                advancing.join();
            }
        }
    }

    @Test
    void aPageThatOnlyLooksLikeAStreamIsNeverReadAndTheConnectionIsClosed() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig = StreamRig.hue();
            rig.server.script(rig.server.streamOf("text/html", hueSnapshot()));
            rig.loop.start();

            StreamRig.until("the answer to be rejected for what it is", () -> log.messages().stream()
                .anyMatch(message -> message.contains("down: not-event-stream")));
            rig.server.awaitConnection(1).awaitClientGone();

            assertThat(rig.mirror.epoch()).isNull();
            assertThat(rig.announced).isEmpty();
            assertThat(rig.loop.openConnections()).isZero();
            rig.reconnect(StreamRig.SECOND);
            assertThat(rig.server.awaitRequest(2)).isNotNull();
        }
    }

    @Test
    void anIdleConnectionReallyClosesAndTheLinkGoesOffline() throws Exception {
        Connection first = online(StreamRig.hue());
        assertThat(rig.link()).isEqualTo(LinkState.OK);

        rig.scheduler.advance(seconds(45));
        first.awaitClientGone();

        assertThat(rig.loop.openConnections()).isZero();
        assertThat(rig.link()).isEqualTo(LinkState.OFFLINE);
    }

    @Test
    void aConnectionTheServiceClosesTakesTheLinkOffline() throws Exception {
        Connection first = online(StreamRig.hue());
        assertThat(rig.link()).isEqualTo(LinkState.OK);

        first.end();
        rig.waiter.awaitUntilRecorded(rig.clock.instant().plus(StreamRig.SECOND));

        assertThat(rig.link()).isEqualTo(LinkState.OFFLINE);
        assertThat(rig.loop.openConnections()).isZero();
        assertThat(rig.scheduler.pendingTasks()).as("the idle watch is stopped with the connection").isZero();
    }

    @Test
    void aLoopParkedInTheBackoffIsWokenWhenTheConnectionEnds() throws Exception {
        BlockingWaiter blocking = new BlockingWaiter();
        rig = new StreamRig(ServiceName.HUE, StreamRig.settings(Duration.ofMillis(300), 1_048_576L, 1_000),
            uri -> uri, blocking, () -> { });
        rig.loop.start();
        Connection first = rig.server.awaitConnection(1);
        blocking.awaitWaits(1);

        first.end();

        blocking.awaitWaits(2);
    }

    @Test
    void aLoopParkedInTheBackoffStopsAtOnceWhenClosed() throws Exception {
        try (LogCapture log = new LogCapture()) {
            BlockingWaiter blocking = new BlockingWaiter();
            rig = new StreamRig(ServiceName.HUE, StreamRig.settings(Duration.ofMillis(300), 1_048_576L, 1_000),
                uri -> uri, blocking, () -> { });
            rig.server.script(FakeEventServer.status(500, null));
            rig.loop.start();
            blocking.awaitWaits(1);

            rig.loop.close();

            assertThat(log.messages()).noneMatch(message -> message.contains("did not stop within"));
            assertThat(log.messages()).noneMatch(message -> message.contains("something other than a close"));
        }
    }

    @Test
    void aWaiterThatFailsIsLoggedAndTheLoopReconnectsInsteadOfDying() throws Exception {
        try (LogCapture log = new LogCapture()) {
            AtomicReference<Waiter> delegate = new AtomicReference<>();
            AtomicInteger calls = new AtomicInteger();
            Waiter flaky = (condition, until) -> {
                if (calls.incrementAndGet() == 1) {
                    throw new IllegalStateException("the waiter broke");
                }
                return delegate.get().awaitUntil(condition, until);
            };
            rig = new StreamRig(ServiceName.HUE, StreamRig.settings(Duration.ofMillis(300), 1_048_576L, 1_000),
                uri -> uri, flaky, () -> { });
            delegate.set(rig.waiter);
            rig.server.script(FakeEventServer.status(500, null));
            rig.loop.start();

            assertThat(rig.server.awaitRequest(2)).as("it came back without the clock moving").isNotNull();
            assertThat(log.messages()).anyMatch(message -> message.contains("wait failed with IllegalStateException"));
            assertThat(log.everything()).noneMatch(text -> text.contains("the waiter broke"));
        }
    }

    @Test
    void trackArtistAndStreamTitleAreNeverLoggedAtAnyLevel() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig = StreamRig.sonos();
            rig.loop.start();
            Connection connection = rig.server.awaitConnection(1);
            String playing = "{\"online\":true,\"playback\":\"PLAYING\",\"volume\":20,"
                + "\"track\":{\"title\":\"Song\",\"artist\":\"Band\"},\"streamTitle\":\"Radio\"}";
            connection.send(Envelopes.frame(RUN, 1, Envelopes.snapshot("sonos", RUN, 1,
                Envelopes.resource("rooms/lounge", playing, "null"),
                Envelopes.resource("rooms/den", "\"Song by Band on Radio\"", "null"))));
            rig.awaitAnnouncements(1);
            connection.send(Envelopes.frame(RUN, 2, Envelopes.state("sonos", RUN, 2, "rooms/lounge",
                playing.replace("PLAYING", "PAUSED"), "null")));
            connection.send(Envelopes.frame(RUN, 3, Envelopes.state("sonos", RUN, 3, "rooms/study",
                "\"Song by Band on Radio\"", "null")));
            connection.send(Envelopes.frame(RUN, 4, Envelopes.command("sonos", RUN, 4, "rooms/lounge",
                new Cmd("play-favourite", "failed", "deck", "urn:home-control:problem:device-offline",
                    "2026-12-05T10:00:00Z"))));
            StreamRig.until("every event to be applied", () -> rig.mirror.latestFailure() != null);
            connection.send("id: run1-5\ndata: {\"type\":\"state\",\"resource\":\"rooms/lounge\",\"seq\":5,"
                + "\"epoch\":\"run1\",\"data\":{\"reported\":{\"track\":{\"title\":\"Song\"}}}, broken Band Radio\n\n");
            rig.reconnect(StreamRig.SECOND);
            assertThat(rig.server.awaitRequest(2)).isNotNull();

            assertThat(log.everything()).isNotEmpty().noneMatch(text -> text.contains("Song"))
                .noneMatch(text -> text.contains("Band")).noneMatch(text -> text.contains("Radio"));
            assertThat(log.messages()).anyMatch(message -> message.contains("unexpected shape for rooms/den"));
            assertThat(log.messages()).anyMatch(message -> message.contains("unexpected shape for rooms/study"));
            assertThat(log.messages()).anyMatch(message -> message.contains("could not be read"));
        }
    }

    private static long outageWarnings(LogCapture log) {
        return log.events().stream().filter(event -> event.getLevel() == Level.WARN
            && event.getFormattedMessage().contains("event stream is down")).count();
    }

    @ParameterizedTest
    @ValueSource(strings = {"end", "reset", "idle", "garbage"})
    void aStreamThatWasOpenAndEndsStartsANewOutageInTheLog(String how) throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig = StreamRig.hue();
            rig.server.script(FakeEventServer.status(500, null));
            rig.loop.start();
            StreamRig.until("the first outage to be logged", () -> outageWarnings(log) == 1);
            rig.reconnect(StreamRig.SECOND);
            Connection connection = rig.server.awaitConnection(1);
            StreamRig.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);

            switch (how) {
                case "end" -> connection.end();
                case "reset" -> connection.reset();
                case "idle" -> rig.scheduler.advance(seconds(45));
                default -> connection.send("id: run1-1\ndata: not json\n\n");
            }

            StreamRig.until("the second outage to be logged as a warning", () -> outageWarnings(log) == 2);
        }
    }

    @Test
    void anOutageThatGoesOnIsLoggedOnceAtWarnAndThenQuietly() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig = StreamRig.hue();
            rig.server.script(FakeEventServer.status(500, null), FakeEventServer.status(500, null),
                FakeEventServer.status(500, null));
            rig.loop.start();

            rig.reconnect(seconds(1));
            rig.reconnect(seconds(2));
            rig.waiter.awaitUntilRecorded(rig.clock.instant().plus(seconds(4)));

            assertThat(outageWarnings(log)).isEqualTo(1);
            assertThat(log.events().stream().filter(event -> event.getLevel() == Level.DEBUG
                && event.getFormattedMessage().contains("still down")).count()).isEqualTo(2);
        }
    }

    @Test
    void aStatusThatIsNotOkIsRefusedWhateverTheContentTypeAndBody() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig = StreamRig.hue();
            rig.server.script(FakeEventServer.answer(500, "text/event-stream", hueSnapshot()));
            rig.loop.start();

            StreamRig.until("the answer to be refused", () -> log.messages().stream()
                .anyMatch(message -> message.contains("down: status-500")));

            assertThat(rig.mirror.epoch()).isNull();
            assertThat(rig.announced).isEmpty();
            assertThat(rig.loop.openConnections()).isZero();
        }
    }

    @Test
    void aLoopThatStartsAfterALongWaitIsHealthyAtOnce() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        rig = StreamRig.hue();
        rig.server.script(rig.server.holdHeaders(release));
        rig.clock.advance(seconds(1_000));

        rig.loop.start();
        rig.server.awaitRequest(1);

        assertThat(rig.liveness.evaluate().healthy()).isTrue();
        release.countDown();
    }

    @Test
    void aLongBackoffKeepsReportingProgressSliceBySlice() throws Exception {
        StreamSettings tight = new StreamSettings(Duration.ofMillis(300), Duration.ofMillis(300),
            Duration.ofMillis(300), seconds(45), seconds(1), seconds(30), seconds(1), seconds(30), seconds(60),
            seconds(2), seconds(3), 1_048_576L, 1_000);
        rig = new StreamRig(ServiceName.HUE, tight);
        for (int index = 0; index < 4; index++) {
            rig.server.script(FakeEventServer.status(500, null));
        }
        rig.loop.start();
        rig.reconnect(seconds(1));
        rig.reconnect(seconds(2));
        rig.reconnect(seconds(2));
        rig.reconnect(seconds(2));

        for (int slice = 0; slice < 3; slice++) {
            rig.reconnect(seconds(2));
            rig.waiter.awaitUntilRecorded(rig.clock.instant().plus(seconds(2)));
            assertThat(rig.liveness.evaluate().healthy()).as("after slice " + slice).isTrue();
        }
    }

    @Test
    void closingALoopWaitsForItsThreadAndDoesNotCallItAFailure() throws Exception {
        try (LogCapture log = new LogCapture()) {
            online(StreamRig.hue());

            rig.loop.close();

            assertThat(Thread.getAllStackTraces().keySet()).noneMatch(thread -> thread.isAlive()
                && thread.getName().equals("deck-events-hue"));
            assertThat(log.messages()).noneMatch(message -> message.contains("is down"));
            assertThat(log.messages()).noneMatch(message -> message.contains("something other than a close"));
            assertThat(log.messages()).noneMatch(message -> message.contains("did not stop"));
        }
    }

    @Test
    void theLoopThreadIsADaemonSoItNeverKeepsTheProcessAlive() throws Exception {
        online(StreamRig.hue());

        assertThat(Thread.getAllStackTraces().keySet().stream()
            .filter(thread -> thread.getName().equals("deck-events-hue") && thread.isAlive()))
            .isNotEmpty().allMatch(Thread::isDaemon);
    }

    @Test
    void closingInterruptsALoopThatIsWaitingForResponseHeaders() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (LogCapture log = new LogCapture()) {
            StreamSettings patient = new StreamSettings(Duration.ofMillis(300), seconds(30), Duration.ofMillis(300),
                seconds(45), seconds(1), seconds(30), seconds(1), seconds(30), seconds(60), seconds(10),
                seconds(120), 1_048_576L, 1_000);
            rig = new StreamRig(ServiceName.HUE, patient);
            rig.server.script(rig.server.holdHeaders(release));
            rig.loop.start();
            rig.server.awaitRequest(1);

            rig.loop.close();

            assertThat(log.messages()).noneMatch(message -> message.contains("did not stop within"));
        } finally {
            release.countDown();
        }
    }

    @Test
    void aThreadThatWillNotStopIsReportedByTheCloseThatCouldNotWaitForIt() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Runnable stuck = () -> {
            entered.countDown();
            while (release.getCount() > 0) {
                LockSupport.parkNanos(1_000_000L);
            }
        };
        try (LogCapture log = new LogCapture()) {
            rig = new StreamRig(ServiceName.HUE, StreamRig.settings(Duration.ofMillis(300), 1_048_576L, 1_000),
                uri -> uri, null, stuck);
            rig.server.script(FakeEventServer.status(500, null));
            rig.loop.start();
            assertThat(entered.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();

            rig.loop.close();

            assertThat(log.messages()).anyMatch(message -> message.contains("stream thread did not stop within"));
        } finally {
            release.countDown();
        }
    }
}
