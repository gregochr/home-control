package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.client.testing.ClaimingClient;
import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.client.testing.FakeEventServer;
import org.gregochr.home.platform.client.testing.FakeEventServer.Connection;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Pause and resume: in an open connection, in a connect, in a back-off, from the handler, before the start and at a
 * shutdown. A resume connects without any clock being moved, which is what shows that nothing is waited out.
 */
class StreamPauseTest {

    private static final String RUN = "run1";
    private static final String LOUNGE = Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null");
    private static final Duration LONG = Duration.ofMinutes(10);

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

    private Connection online() throws Exception {
        rig.loop.start();
        Connection connection = rig.server.awaitConnection(1);
        LoopBench.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
        connection.send(snapshot(1));
        rig.awaitAnnouncements(1);
        return connection;
    }

    private void awaitParked() {
        LoopBench.until("the loop to be parked in its pause", () -> rig.loop.parked());
    }

    private String resumeHeader(int request) throws InterruptedException {
        return rig.server.awaitRequest(request).headers().get("last-event-id");
    }

    @Test
    void aPauseEndsTheConnectionAndOpensNoOtherAndCountsAsAliveHoweverLong() throws Exception {
        rig = FollowerRig.hue();
        Connection first = online();

        try (LogCapture log = new LogCapture()) {
            rig.loop.pause();
            first.awaitClientGone();
            awaitParked();
            rig.clock.advance(LONG);

            assertThat(rig.liveness.evaluate().healthy()).as("well past the liveness limit").isTrue();
            assertThat(rig.link()).isEqualTo(LinkState.OFFLINE);
            assertThat(rig.server.requests()).hasSize(1);
            assertThat(rig.disconnects).hasValue(1);
            assertThat(log.messages()).noneMatch(message -> message.contains("is down"));
        }

        rig.loop.resume();

        assertThat(resumeHeader(2)).isEqualTo("run1-1");
        assertThat(rig.liveness.evaluate().healthy()).as("progress is fresh as it leaves the pause").isTrue();
    }

    @Test
    void aPauseInABackOffEndsItAndAResumeConnectsAtOnce() throws Exception {
        rig = FollowerRig.hue();
        rig.server.script(FakeEventServer.status(500, null));
        rig.loop.start();
        rig.waiter.awaitUntilRecorded(rig.clock.instant().plus(LoopBench.SECOND));

        rig.loop.pause();
        awaitParked();
        rig.clock.advance(LONG);
        assertThat(rig.server.requests()).hasSize(1);
        rig.loop.resume();

        assertThat(rig.server.awaitRequest(2)).isNotNull();
    }

    @Test
    void aPauseAndResumeTogetherInABackOffStillEndIt() throws Exception {
        ParkingWaiter[] real = new ParkingWaiter[1];
        AtomicBoolean pressed = new AtomicBoolean();
        // From inside the back-off's own wait, on the loop's thread: both happen before it looks again.
        rig = FollowerRig.of(LoopBench.hueSettings(), (condition, deadline) -> {
            if (!pressed.getAndSet(true)) {
                rig.loop.pause();
                rig.loop.resume();
                return true;
            }
            return real[0].awaitUntil(condition, deadline);
        }, () -> { });
        real[0] = rig.waiter;
        rig.server.script(FakeEventServer.status(500, null));

        rig.loop.start();

        // The clock never moves, so only the pause can have ended the back-off.
        assertThat(rig.server.awaitRequest(2)).isNotNull();
    }

    @Test
    void aPauseWhileHeadersAreAwaitedGivesUpTheConnectAtOnce() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (LogCapture log = new LogCapture()) {
            // A headers timeout far beyond the test's patience: only the pause can end this connect in time.
            rig = FollowerRig.of(LoopBench.shortTimeouts(Duration.ofMinutes(5), 1_048_576L));
            // Held far longer than the test waits, so that the service never ends the wait for it.
            rig.server.script((socket, connection) -> release.await(3 * TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS));
            rig.loop.start();
            rig.server.awaitRequest(1);

            rig.loop.pause();
            LoopBench.until("the loop to be parked well before the headers timeout", () -> rig.loop.parked());
            rig.loop.resume();

            assertThat(rig.server.awaitRequest(2)).isNotNull();
            assertThat(log.messages()).noneMatch(message -> message.contains("is down"));
        } finally {
            release.countDown();
        }
    }

    @Test
    void aPauseBetweenTheStartOfAConnectAndItsSessionEndsIt() throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Thread> holder = new AtomicReference<>();
        rig = FollowerRig.hue();
        // The ordering lock is held by another thread, so the loop blocks as it begins the connection: it has looked
        // at the pause already and has no session yet.
        rig.onUnreadable = () -> {
            holding.countDown();
            try {
                release.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        holder.set(new Thread(() -> rig.loop.order().sequenceBroken(0), "order-holder"));
        holder.get().start();
        assertThat(holding.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();
        rig.loop.start();
        LoopBench.until("the loop to block as it begins", () -> Thread.getAllStackTraces().keySet().stream()
            .anyMatch(thread -> "deck-events-hue".equals(thread.getName())
                && thread.getState() == Thread.State.WAITING));

        rig.loop.pause();
        release.countDown();

        awaitParked();
        assertThat(rig.server.requests()).isEmpty();
        Bounded.join(holder.get(), TestPatience.NETWORK);
    }

    @Test
    void aPauseAsTheRequestGoesOutCancelsIt() throws Exception {
        rig = FollowerRig.hue();
        AtomicReference<StreamSession> session = new AtomicReference<>();
        ClaimingClient client = ClaimingClient.silent(() -> session.get().finish(StreamSession.End.PAUSED, "paused"));
        StreamOrder order = new StreamOrder(event -> StreamHandler.NOTHING, null);
        // A headers timeout far beyond the test's patience: only the cancel can end this connect in time.
        session.set(new StreamSession(new StreamSession.Parts(client, rig.server.eventsUri(),
            LoopBench.shortTimeouts(Duration.ofMinutes(5), 1_048_576L), rig.environment(), order,
            new EventReader("hue"), rig.freshness, () -> { }, new AtomicInteger(),
            FollowerRig.stream("hue", rig.server.eventsUri()), () -> { }, () -> { },
            tick -> { }), order.begin().generation(),
            null));
        AtomicReference<StreamSession.Result> result = new AtomicReference<>();
        Thread runner = new Thread(() -> {
            try {
                result.set(session.get().run());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "session-runner");
        runner.start();

        Bounded.join(runner, TestPatience.NETWORK);

        assertThat(result.get().end()).isEqualTo(StreamSession.End.PAUSED);
        assertThat(client.sent().isCancelled()).isTrue();
    }

    @Test
    void aPauseBeforeTheStartOpensNothingUntilTheResume() throws Exception {
        rig = FollowerRig.hue();
        rig.loop.pause();
        rig.loop.start();
        awaitParked();
        assertThat(rig.server.requests()).isEmpty();

        rig.loop.resume();

        assertThat(rig.server.awaitRequest(1)).isNotNull();
    }

    @Test
    void aPauseFromTheHandlerLetsThatEventCountAndStopsThere() throws Exception {
        rig = FollowerRig.hue();
        rig.onEvent = event -> rig.loop.pause();
        rig.loop.start();
        Connection first = rig.server.awaitConnection(1);

        first.send(snapshot(1) + snapshot(2));
        first.awaitClientGone();
        awaitParked();

        assertThat(rig.seqs()).containsExactly(1L);
        rig.onEvent = event -> { };
        rig.loop.resume();
        assertThat(resumeHeader(2)).isEqualTo("run1-1");
    }

    @Test
    void aHandlerThatPausesAndThrowsIsGivenTheEventAgainAfterTheResume() throws Exception {
        rig = FollowerRig.hue();
        Connection first = online();
        AtomicBoolean full = new AtomicBoolean(true);
        rig.onEvent = event -> {
            if (full.getAndSet(false)) {
                rig.loop.pause();
                throw new IllegalStateException("disk full");
            }
        };

        first.send(Envelopes.frame(RUN, 2, Envelopes.state("hue", RUN, 2, "rooms/lounge", Envelopes.HUE_DARK,
            "null")));
        first.awaitClientGone();
        awaitParked();
        rig.loop.resume();

        assertThat(resumeHeader(2)).isEqualTo("run1-1");
    }

    @Test
    void aShutdownWhilePausedEndsTheThreadAndStaysHealthy() throws Exception {
        rig = FollowerRig.of(LoopBench.patientSettings());
        Connection first = online();
        rig.loop.pause();
        first.awaitClientGone();
        awaitParked();

        rig.loop.close();

        assertThat(Thread.getAllStackTraces().keySet())
            .noneMatch(thread -> thread.isAlive() && "deck-events-hue".equals(thread.getName()));
        rig.clock.advance(LONG);
        assertThat(rig.liveness.evaluate().healthy()).isTrue();
    }

    @Test
    void aWaiterThatFailsInAPauseIsLoggedAndTheLoopStillResumes() throws Exception {
        rig = FollowerRig.hue();
        rig.loop.pause();
        rig.waiter.failNextWait(new IllegalStateException("waiter"));

        try (LogCapture log = new LogCapture()) {
            rig.loop.start();
            LoopBench.until("the failure to be logged", () -> log.messages()
                .contains("The hue stream loop's wait failed with IllegalStateException; it goes on"));
            awaitParked();
            rig.loop.resume();

            assertThat(rig.server.awaitRequest(1)).isNotNull();
        }
    }

    @Test
    void aResumeWithoutAPauseDoesNothing() throws Exception {
        rig = FollowerRig.hue();
        online();

        rig.loop.resume();

        assertThat(rig.link()).isEqualTo(LinkState.OK);
        assertThat(rig.loop.openConnections()).isEqualTo(1);
    }
    /** A pause is not the loop being stuck, and what was last done before it says nothing once it is over. */
    @Test
    void aLoopIsNotCalledStuckInALongPauseOrAsItComesOutOfOne() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try {
            // Waits for a signal alone, so that nothing is done however far the clock moves during the pause.
            rig = FollowerRig.of(LoopBench.shortTimeouts(Duration.ofMinutes(5), 1_048_576L), (condition, deadline) -> {
                condition.await();
                return true;
            }, () -> { });
            rig.server.script(rig.server.holdHeaders(release), rig.server.holdHeaders(release));
            rig.loop.start();
            rig.server.awaitRequest(1);
            rig.loop.pause();
            LoopBench.until("the loop to be parked", rig.loop::parked);

            rig.clock.advance(Duration.ofSeconds(121));
            assertThat(rig.liveness.evaluate().healthy()).as("paused").isTrue();
            rig.loop.resume();
            rig.server.awaitRequest(2);

            assertThat(rig.liveness.evaluate().healthy()).as("waiting for the headers after it").isTrue();
        } finally {
            release.countDown();
        }
    }
}
