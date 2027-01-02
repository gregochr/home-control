package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.client.testing.FakeEventServer.Connection;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * One session and its sink on their own, without a loop: what a session counts, records and reports as it is opened,
 * heard, caught up, cancelled and finished, and what waiting for it to go quiet waits for.
 */
class StreamSessionDirectTest {

    private static final String RUN = "run1";

    private final HttpClient client = HttpClient.newHttpClient();
    private final AtomicInteger open = new AtomicInteger();
    private final AtomicInteger progressCalls = new AtomicInteger();
    private final AtomicReference<StreamSession.Result> result = new AtomicReference<>();
    private Freshness freshness;
    private FollowerRig rig;
    private StreamOrder order;
    private StreamSession session;
    private Runnable beforeTail = () -> { };
    private Runnable listener = () -> { };

    @AfterEach
    void stop() throws Exception {
        client.shutdownNow();
        if (rig != null) {
            rig.close();
        }
    }

    private StreamSession newSession(boolean resumed) throws Exception {
        rig = FollowerRig.hue();
        freshness = new Freshness(Duration.ofSeconds(30), rig.clock.ticker());
        order = new StreamOrder(event -> () -> listener.run(), null);
        StreamSession.Parts parts = new StreamSession.Parts(client, rig.server.eventsUri(),
            StreamSettings.defaults(), rig.environment(), order, new EventReader("hue"), freshness,
            progressCalls::incrementAndGet, open, FollowerRig.stream("hue", rig.server.eventsUri()),
            () -> beforeTail.run(), () -> { },
            tick -> { });
        session = new StreamSession(parts, order.begin().generation(), resumed ? RUN + "-1" : null);
        return session;
    }

    private Thread running() {
        Thread runner = new Thread(() -> {
            try {
                result.set(session.run());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "session-runner");
        runner.start();
        return runner;
    }

    private void awaitEnded(Thread runner) throws InterruptedException {
        runner.join(TestPatience.NETWORK.toMillis());
        assertThat(runner.isAlive()).as("the session returned").isFalse();
    }

    private StreamSink sink(boolean resumed) {
        return new StreamSink("hue", 1, resumed, order, new EventReader("hue"), session);
    }

    @Test
    void openingCountsOnceAndFinishingReleasesOnceHoweverOftenItIsCalled() throws Exception {
        newSession(false);
        Thread runner = running();
        Connection connection = rig.server.awaitConnection(1);
        FollowerRig.until("the connection to count and be reported open",
            () -> open.get() == 1 && freshness.connected() && progressCalls.get() == 1);
        assertThat(freshness.connected()).isTrue();
        assertThat(progressCalls).as("opening is progress").hasValue(1);

        assertThat(session.finish(StreamSession.End.STOPPED, "stopped")).isTrue();
        assertThat(session.finish(StreamSession.End.FAILED, "again")).isFalse();
        awaitEnded(runner);
        connection.awaitClientGone();

        assertThat(open).hasValue(0);
        assertThat(freshness.connected()).isFalse();
        assertThat(result.get().end()).isEqualTo(StreamSession.End.STOPPED);
        assertThat(result.get().reason()).isEqualTo("stopped");
    }

    @Test
    void aSessionFinishedBeforeTheAnswerClaimsNothingAndCountsNothing() throws Exception {
        newSession(false);
        session.finish(StreamSession.End.STOPPED, "stopped");

        StreamSession.Result outcome = session.run();

        assertThat(outcome.end()).isEqualTo(StreamSession.End.STOPPED);
        assertThat(open).hasValue(0);
        assertThat(freshness.connected()).isFalse();
        assertThat(progressCalls).hasValue(0);
    }

    @Test
    void whatTheBodyDeliversCountsAsActivityAndAsProgress() throws Exception {
        newSession(false);
        Thread runner = running();
        Connection connection = rig.server.awaitConnection(1);
        FollowerRig.until("the connection to count", () -> open.get() == 1);
        rig.clock.advance(Duration.ofSeconds(10));

        connection.send(": heartbeat\n\n");

        FollowerRig.until("the comment to be heard", () -> progressCalls.get() == 2);
        assertThat(freshness.activityAge()).isLessThan(Duration.ofSeconds(5));
        session.finish(StreamSession.End.STOPPED, "stopped");
        awaitEnded(runner);
    }

    @Test
    void catchingUpTwiceKeepsTheFirstMoment() throws Exception {
        newSession(false);
        Thread runner = running();
        rig.server.awaitConnection(1);
        FollowerRig.until("the connection to count", () -> open.get() == 1);
        long first = rig.clock.ticker().getAsLong();

        session.caughtUp();
        rig.clock.advance(Duration.ofSeconds(5));
        session.caughtUp();
        session.finish(StreamSession.End.STOPPED, "stopped");
        awaitEnded(runner);

        assertThat(result.get().caughtUpTick()).isEqualTo(first);
    }

    @Test
    void cancellingTheBodyClosesTheConnectionAndTheSessionEndsCleanly() throws Exception {
        newSession(false);
        Thread runner = running();
        Connection connection = rig.server.awaitConnection(1);
        FollowerRig.until("the connection to count", () -> open.get() == 1);

        session.cancel();

        connection.awaitClientGone();
        // The client reports the cancelled body as a failure and the finish below is a stop: whichever comes first
        // ends the session, and either way it ends once, with nothing left counted open.
        session.finish(StreamSession.End.STOPPED, "stopped");
        awaitEnded(runner);
        assertThat(session.awaitQuiescent(TestPatience.NETWORK)).as("the closing is over").isTrue();
        assertThat(result.get().end()).isIn(StreamSession.End.STOPPED, StreamSession.End.FAILED);
        assertThat(open).hasValue(0);
        assertThat(freshness.connected()).isFalse();
    }

    @Test
    void theSinkContinuesOnlyWhileTheSessionIsLive() throws Exception {
        newSession(false);
        StreamSink sink = sink(false);

        assertThat(sink.shouldContinue()).isTrue();
        session.finish(StreamSession.End.STOPPED, "stopped");

        assertThat(sink.shouldContinue()).isFalse();
    }

    @Test
    void aListenerToldOfASnapshotAlreadySeesTheConnectionAsCaughtUp() throws Exception {
        AtomicReference<String> seen = new AtomicReference<>("");
        listener = () -> seen.updateAndGet(links -> links + freshness.link() + " ");
        newSession(false);
        freshness.opened();

        sink(false).event(RUN + "-1", Envelopes.snapshot("hue", RUN, 1,
            Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null")));
        sink(false).event(RUN + "-2", Envelopes.state("hue", RUN, 2, "rooms/lounge", Envelopes.HUE_DARK, "null"));

        assertThat(seen.get()).as("the snapshot and the change were announced, both after catching up")
            .isEqualTo("OK OK ");
    }

    @Test
    void anEventIsActivityAndACommentIsCaughtUpOnlyOnAResumedConnection() throws Exception {
        newSession(false);
        freshness.opened();
        rig.clock.advance(Duration.ofSeconds(10));
        sink(false).event(RUN + "-1", Envelopes.snapshot("hue", RUN, 1,
            Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null")));
        assertThat(freshness.activityAge()).as("the event was heard")
            .isLessThan(Duration.ofSeconds(5));
        assertThat(freshness.link()).as("a snapshot catches up").isEqualTo(LinkState.OK);

        Freshness other = new Freshness(Duration.ofSeconds(30), rig.clock.ticker());
        StreamSession.Parts parts = new StreamSession.Parts(client, rig.server.eventsUri(),
            StreamSettings.defaults(), rig.environment(), order, new EventReader("hue"), other,
            () -> { }, new AtomicInteger(), FollowerRig.stream("hue", rig.server.eventsUri()), () -> { }, () -> { },
            tick -> { });
        StreamSession fresh = new StreamSession(parts, order.begin().generation(), null);
        StreamSession resumedSession = new StreamSession(parts, order.begin().generation(), RUN + "-1");
        other.opened();

        new StreamSink("hue", 1, false, order, new EventReader("hue"), fresh)
            .comment("heartbeat");
        assertThat(other.link()).as("a comment on a new connection is no catch-up")
            .isEqualTo(LinkState.SYNCING);

        new StreamSink("hue", 1, true, order, new EventReader("hue"), resumedSession)
            .comment("heartbeat");
        assertThat(other.link()).as("on a resumed one it is").isEqualTo(LinkState.OK);
    }

    /** The rest of a read that ended the connection is not listened to: no time may follow what was not taken. */
    @Test
    void aTimeReadAfterTheConnectionHasEndedIsNotPassedOn() throws Exception {
        newSession(false);
        order = new StreamOrder(rig.handler(), null);
        order.begin();
        StreamSink sink = sink(false);
        sink.event(RUN + "-1", Envelopes.snapshot("hue", RUN, 1,
            Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null")));
        sink.comment("ts 2027-01-10T09:00:00.000Z");

        session.finish(StreamSession.End.SKIPPED, "unusable-event");
        sink.comment("ts 2027-01-10T10:00:00.000Z");

        assertThat(rig.heard).extracting(Object::toString).containsExactly("2027-01-10T09:00:00Z");
    }

    @Test
    void waitingForQuietEndsWhenTheLastCallbackIsOverAndSaysFalseWhileOneRuns() throws Exception {
        newSession(false);

        assertThat(session.awaitQuiescent(Duration.ofMillis(20))).isTrue();
        session.enter();
        assertThat(session.awaitQuiescent(Duration.ofMillis(20))).isFalse();

        AtomicBoolean quiet = new AtomicBoolean();
        CountDownLatch done = new CountDownLatch(1);
        Thread waiter = new Thread(() -> {
            try {
                quiet.set(session.awaitQuiescent(TestPatience.SOCKET));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            done.countDown();
        }, "quiet-waiter");
        waiter.start();
        FollowerRig.until("the waiter to be parked", () -> waiter.getState() == Thread.State.TIMED_WAITING);

        session.exit();

        // 5 s, not patience: it must stay well under the SOCKET timeout the waiter was given, or "woken by the
        // exit, not by the timeout" would prove nothing.
        assertThat(done.await(5, TimeUnit.SECONDS)).as("woken by the exit, not by the timeout").isTrue();
        assertThat(quiet).isTrue();
    }

    @Test
    void waitingForQuietAlsoWaitsForTheEndOfTheClosingAndIsWokenByIt() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        beforeTail = () -> {
            entered.countDown();
            try {
                release.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        newSession(false);
        Thread finishing = new Thread(() -> session.finish(StreamSession.End.STOPPED, "stopped"), "finisher");
        finishing.start();
        assertThat(entered.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();
        assertThat(session.awaitQuiescent(Duration.ofMillis(20))).as("the closing is still going on").isFalse();

        AtomicBoolean quiet = new AtomicBoolean();
        CountDownLatch done = new CountDownLatch(1);
        Thread waiter = new Thread(() -> {
            try {
                quiet.set(session.awaitQuiescent(TestPatience.SOCKET));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            done.countDown();
        }, "quiet-waiter");
        waiter.start();
        FollowerRig.until("the waiter to be parked", () -> waiter.getState() == Thread.State.TIMED_WAITING);

        release.countDown();

        // 5 s, not patience: well under the SOCKET timeout the waiter was given (see above).
        assertThat(done.await(5, TimeUnit.SECONDS)).as("woken by the end of the closing").isTrue();
        assertThat(quiet).isTrue();
        Bounded.join(finishing, TestPatience.NETWORK);
    }

    @Test
    void aSessionEndedWhileItsIdleCheckIsBeingStartedStopsTheCheckItself() throws Exception {
        newSession(false);
        AtomicInteger cancels = new AtomicInteger();
        Scheduler racing = new Scheduler() {
            @Override
            public ScheduledHandle schedule(Runnable task, Duration delay) {
                return rig.scheduler.schedule(task, delay);
            }

            @Override
            public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
                // The session ends after the check is created and before the session has recorded it, so finish()
                // finds no check to stop: only the line under test can.
                session.finish(StreamSession.End.STOPPED, "stopped");
                return cancels::incrementAndGet;
            }
        };
        StreamEnvironment base = rig.environment();
        StreamSession.Parts parts = new StreamSession.Parts(client, rig.server.eventsUri(),
            StreamSettings.defaults(), new StreamEnvironment(base.ticker(), racing, base.waiter(), base.random(),
                base.liveness()), order, new EventReader("hue"), freshness,
            progressCalls::incrementAndGet, open, FollowerRig.stream("hue", rig.server.eventsUri()), () -> { },
            () -> { },
            tick -> { });
        session = new StreamSession(parts, order.begin().generation(), null);

        StreamSession.Result outcome = session.run();

        assertThat(outcome.end()).isEqualTo(StreamSession.End.STOPPED);
        assertThat(cancels).as("the idle check was cancelled, once").hasValue(1);
        assertThat(session.awaitQuiescent(TestPatience.NETWORK)).isTrue();
        assertThat(open).hasValue(0);
    }
    /** A comment ahead of the first snapshot says the service is there, not that anything of it is known. */
    @Test
    void aCommentAheadOfTheFirstSnapshotDoesNotCatchAFreshStreamUp() throws Exception {
        try (FollowerRig bench = FollowerRig.hue()) {
            bench.loop.start();
            Connection connection = bench.server.awaitConnection(1);
            bench.clock.advance(Duration.ofSeconds(1));

            connection.send(": heartbeat\n\n");

            LoopBench.until("the comment to arrive", () -> Duration.ZERO.equals(bench.freshness.activityAge()));
            connection.send(": marker\n\n");
            bench.clock.advance(Duration.ofSeconds(1));
            connection.send(": marker\n\n");
            LoopBench.until("the last comment", () -> Duration.ZERO.equals(bench.freshness.activityAge()));
            assertThat(bench.link()).isNotEqualTo(LinkState.OK);
        }
    }

    @Test
    void aPauseBeforeTheRequestIsSentHasNothingToCancel() throws Exception {
        StreamSession early = newSession(false);

        assertThat(early.finish(StreamSession.End.PAUSED, "paused")).isTrue();

        assertThat(early.run().end()).isEqualTo(StreamSession.End.PAUSED);
    }

    @Test
    void aSessionThatHasAlreadyEndedAsksForNothing() throws Exception {
        StreamSession ended = newSession(false);
        ended.finish(StreamSession.End.STOPPED, "stopped");

        assertThat(ended.run().end()).isEqualTo(StreamSession.End.STOPPED);

        assertThat(rig.server.requests()).isEmpty();
    }
}
