package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.net.URI;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.client.testing.FakeEventServer;
import org.gregochr.home.platform.client.testing.FakeEventServer.Connection;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** What a follower's handler and caller can rely on: the position, the names given, and what it is told of. */
class StreamLoopResumeTest {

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
        return Envelopes.frame(RUN, seq, Envelopes.state("hue", RUN, seq, "rooms/lounge", Envelopes.HUE_DARK, "null"));
    }

    private Connection open(int number) throws Exception {
        Connection connection = rig.server.awaitConnection(number);
        LoopBench.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
        return connection;
    }

    /** Opens the first connection of a started rig and gives it a snapshot of seq 1. */
    private Connection online() throws Exception {
        rig.loop.start();
        Connection connection = open(1);
        connection.send(snapshot(1));
        rig.awaitAnnouncements(1);
        return connection;
    }

    private String resumeHeader(int request) throws InterruptedException {
        return rig.server.awaitRequest(request).headers().get("last-event-id");
    }

    @Test
    void aStartingPositionIsResumedFromAndAQuietReplayIsAccepted() throws Exception {
        rig = FollowerRig.from(new StreamPosition(RUN, 7, "run1-7"));
        rig.loop.start();
        Connection connection = open(1);
        assertThat(resumeHeader(1)).isEqualTo("run1-7");

        connection.send(state(8) + ": heartbeat\n\n");

        LoopBench.until("the replay to be taken and caught up", () -> rig.link() == LinkState.OK);
        rig.awaitAnnouncements(1);
        assertThat(rig.seqs()).containsExactly(8L);
        assertThat(rig.loop.protocolErrors()).isZero();
    }

    @Test
    void anEventTheHandlerThrewOnIsAskedForAndGivenAgain() throws Exception {
        rig = FollowerRig.hue();
        Connection first = online();
        AtomicBoolean failing = new AtomicBoolean(true);
        rig.onEvent = event -> {
            if (event.seq() == 2 && failing.getAndSet(false)) {
                throw new IllegalStateException("disk");
            }
        };

        try (LogCapture log = new LogCapture()) {
            first.send(state(2));
            first.awaitClientGone();
            rig.reconnect(LoopBench.SECOND);
            Connection second = rig.server.awaitConnection(2);

            assertThat(resumeHeader(2)).isEqualTo("run1-1");
            second.send(state(2));
            rig.awaitAnnouncements(1);

            assertThat(rig.seqs()).containsExactly(1L, 2L, 2L);
            assertThat(log.messages()).contains("The hue event stream is down: IllegalStateException");
        }
    }

    @Test
    void aSnapshotTheHandlerThrewOnIsStartedFromAfresh() throws Exception {
        rig = FollowerRig.hue();
        rig.onEvent = event -> {
            throw new IllegalStateException("disk");
        };
        rig.loop.start();
        Connection first = open(1);

        first.send(snapshot(1));
        first.awaitClientGone();
        rig.reconnect(LoopBench.SECOND);

        assertThat(resumeHeader(2)).isNull();
        assertThat(rig.loop.epochChanges()).isZero();
    }

    @Test
    void theHandlerHearsOfHeartbeatsAndOfTheDisconnectOfAConnectionThatOpened() throws Exception {
        rig = FollowerRig.hue();
        Connection connection = online();

        connection.send(": heartbeat\n\n");
        LoopBench.until("the heartbeat", () -> rig.heartbeats.get() == 1);
        assertThat(rig.disconnects).hasValue(0);
        connection.end();

        LoopBench.until("the disconnect", () -> rig.disconnects.get() == 1);
    }

    @Test
    void anInterruptedConnectionIsADisconnectToo() throws Exception {
        rig = FollowerRig.hue();
        online();
        Thread loopThread = Thread.getAllStackTraces().keySet().stream()
            .filter(thread -> thread.isAlive() && thread.getName().equals("deck-events-hue")).findFirst()
            .orElseThrow();
        LoopBench.until("the loop to wait for the connection",
            () -> loopThread.getState() == Thread.State.TIMED_WAITING);

        loopThread.interrupt();
        Bounded.join(loopThread, TestPatience.NETWORK);

        assertThat(rig.disconnects).hasValue(1);
    }

    @Test
    void aFailedOpenIsNoDisconnect() throws Exception {
        rig = FollowerRig.hue();
        rig.server.script(FakeEventServer.status(500, null), FakeEventServer.status(503, null));
        rig.loop.start();

        rig.reconnect(LoopBench.SECOND);
        rig.reconnect(LoopBench.SECOND.multipliedBy(2));
        rig.server.awaitRequest(3);

        assertThat(rig.disconnects).hasValue(0);
    }

    @Test
    void aHandlerThatThrowsOnADisconnectIsLoggedAndTheLoopGoesOn() throws Exception {
        rig = FollowerRig.hue();
        rig.onDisconnect = () -> {
            throw new IllegalStateException("disk");
        };

        try (LogCapture log = new LogCapture()) {
            online().end();
            rig.reconnect(LoopBench.SECOND);

            assertThat(rig.server.awaitRequest(2)).isNotNull();
            assertThat(log.messages()).contains(
                "The hue stream's handler threw IllegalStateException on a disconnect");
        }
    }

    @Test
    void theHandlerHearsOfAPayloadThatCouldNotBeRead() throws Exception {
        rig = FollowerRig.hue();
        Connection connection = online();

        connection.send("id: run1-2\ndata: nonsense\n\n");
        connection.awaitClientGone();
        rig.reconnect(LoopBench.SECOND);

        assertThat(resumeHeader(2)).isNull();
        assertThat(rig.unreadables).hasValue(1);
        assertThat(rig.loop.protocolErrors()).isEqualTo(1);
    }

    @Test
    void theStreamIsOpenedAndRunUnderTheNamesItWasGiven() throws Exception {
        rig = FollowerRig.hue();
        URI uri = rig.server.eventsUri();
        FollowedStream named = new FollowedStream("lights", uri, "history", "history-follow-lights",
            "history-http-lights-", "history-check-lights");
        StreamLoop loop = new StreamLoop(named, LoopBench.hueSettings(), rig.environment(),
            new Freshness(LoopBench.SECOND, rig.clock.ticker()), event -> StreamHandler.NOTHING);
        try {
            loop.start();

            assertThat(rig.server.awaitRequest(1).headers()).containsEntry("x-client-id", "history");
            assertThat(Thread.getAllStackTraces().keySet()).extracting(Thread::getName)
                .contains("history-follow-lights");
            rig.clock.advance(LoopBench.SECOND.multipliedBy(600));
            assertThat(rig.liveness.evaluate().checks()).containsKey("history-check-lights");
        } finally {
            loop.close();
        }
    }
    /** A replay may stop anywhere, so only a comment says that a resumed connection has all of it. */
    @Test
    void aReplayedStateAloneDoesNotCatchAResumedConnectionUp() throws Exception {
        rig = FollowerRig.from(new StreamPosition(RUN, 7, "run1-7"));
        rig.loop.start();
        Connection connection = open(1);

        connection.send(state(8) + state(9));

        rig.awaitAnnouncements(2);
        assertThat(rig.link()).isEqualTo(LinkState.SYNCING);
    }

    @Test
    void aServiceThatStartedAgainCountsOneChangeOfEpoch() throws Exception {
        rig = FollowerRig.hue();
        online().end();
        rig.reconnect(Duration.ofSeconds(1));

        open(2).send(Envelopes.frame("run2", 1, Envelopes.snapshot("hue", "run2", 1, LOUNGE)));

        rig.awaitAnnouncements(1);
        assertThat(rig.loop.epochChanges()).isEqualTo(1);
    }
}
