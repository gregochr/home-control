package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.client.testing.FakeEventServer;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The corners of the loop, the session, the sink and the idle watch that the main scenarios do not reach. */
class StreamEdgesTest {

    private static final String RUN = "run1";

    private FollowerRig rig;
    private Freshness freshness;

    @AfterEach
    void stop() throws Exception {
        if (rig != null) {
            rig.close();
        }
    }

    private static Duration seconds(long count) {
        return Duration.ofSeconds(count);
    }

    @Test
    void aLoopCannotBeStartedTwice() throws Exception {
        rig = FollowerRig.hue();
        rig.loop.start();

        assertThatThrownBy(rig.loop::start).isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("hue").hasMessageContaining("already started");
    }

    @Test
    void aLoopThatNeverStartedIsHealthyAndClosesQuietly() throws Exception {
        rig = FollowerRig.hue();
        rig.clock.advance(seconds(600));

        assertThat(rig.liveness.evaluate().healthy()).isTrue();
        rig.loop.close();
        rig.loop.close();
        assertThat(rig.liveness.evaluate().healthy()).isTrue();
        assertThat(rig.server.requests()).isEmpty();
    }

    @Test
    void askingForAStopEndsTheConnectionAndTheThreadWithoutWaitingForThem() throws Exception {
        rig = FollowerRig.hue();
        rig.loop.start();
        FakeEventServer.Connection first = rig.server.awaitConnection(1);

        rig.loop.requestStop();

        first.awaitClientGone();
        FollowerRig.until("the loop thread to end", () -> Thread.getAllStackTraces().keySet().stream()
            .noneMatch(thread -> thread.getName().equals("deck-events-hue") && thread.isAlive()));
        assertThat(rig.loop.openConnections()).isZero();
    }

    @Test
    void aStoppedLoopIsHealthyHoweverLongItIsLeft() throws Exception {
        rig = FollowerRig.hue();
        rig.loop.start();
        rig.server.awaitConnection(1);
        rig.loop.close();

        rig.scheduler.advance(seconds(600));

        assertThat(rig.liveness.evaluate().healthy()).isTrue();
    }

    @Test
    void aCloseWhoseCallerIsInterruptedStillReleasesTheClient() throws Exception {
        rig = FollowerRig.hue();
        rig.loop.start();
        rig.server.awaitConnection(1);

        Thread.currentThread().interrupt();
        try {
            rig.loop.close();
            assertThat(Thread.currentThread().isInterrupted()).as("the interrupt is kept for the caller").isTrue();
        } finally {
            assertThat(Thread.interrupted()).isTrue();
        }
    }

    @Test
    void anInterruptThatIsNotACloseEndsTheLoopWithAWarning() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig = FollowerRig.hue();
            rig.server.script(FakeEventServer.status(500, null));
            rig.loop.start();
            rig.waiter.awaitUntilRecorded(rig.clock.instant().plus(seconds(1)));

            var loopThread = Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.isAlive() && thread.getName().equals("deck-events-hue")).findFirst()
                .orElseThrow();

            loopThread.interrupt();
            loopThread.join(seconds(5)); // it ends the moment it is interrupted

            assertThat(loopThread.isAlive()).as("the loop ends on an interrupt that is not a close").isFalse();
            assertThat(log.events()).anySatisfy(event -> {
                assertThat(event.getLevel().toString()).isEqualTo("WARN");
                assertThat(event.getFormattedMessage()).contains("interrupted by something other than a close");
            });
        }
    }

    @Test
    void anAddressTheClientRefusesIsABackoffAndNotACrash() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig = FollowerRig.of(FollowerRig.settings(Duration.ofMillis(300), 1_048_576L),
                uri -> URI.create("ftp://127.0.0.1:" + uri.getPort() + "/v1/events"));
            rig.loop.start();

            rig.reconnect(seconds(1));
            rig.reconnect(seconds(2));

            assertThat(log.messages()).anyMatch(message -> message.contains("IllegalArgumentException"));
            assertThat(rig.server.requests()).isEmpty();
        }
    }

    @Test
    void aLongBackoffIsWaitedInSlicesSoTheLoopKeepsReportingProgress() throws Exception {
        StreamSettings sliced = new StreamSettings(Duration.ofMillis(300), Duration.ofMillis(300),
            Duration.ofMillis(300), seconds(45), seconds(1), seconds(30), seconds(1), seconds(30), seconds(60),
            seconds(2), seconds(120), 1_048_576L);
        rig = FollowerRig.of(sliced);
        for (int index = 0; index < 4; index++) {
            rig.server.script(FakeEventServer.status(500, null));
        }
        rig.loop.start();

        rig.reconnect(seconds(1));
        rig.reconnect(seconds(2));
        rig.reconnect(seconds(2));
        rig.reconnect(seconds(2));

        assertThat(rig.server.awaitRequest(4)).isNotNull();
        assertThat(rig.liveness.evaluate().healthy()).isTrue();
    }

    @Test
    void aRetryAfterThatIsNotAShortNumberIsIgnoredAndTheRefusalIsStillKnownAsOne() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig = FollowerRig.hue();
            rig.server.script(FakeEventServer.status(503, "tomorrow"), FakeEventServer.status(503, "1000000"),
                FakeEventServer.status(503, "-5"), FakeEventServer.status(503, ""));
            rig.loop.start();

            rig.reconnect(seconds(1));
            rig.reconnect(seconds(2));
            rig.reconnect(seconds(4));
            rig.reconnect(seconds(8));

            assertThat(rig.server.awaitRequest(5)).isNotNull();
            assertThat(log.messages()).filteredOn(message -> message.contains("status-503")).as("each is a refusal")
                .hasSize(4);
        }
    }

    @Test
    void aRetryAfterOfUpToSixDigitsIsHonouredAndHeldToTheLongestBackoff() throws Exception {
        rig = FollowerRig.hue();
        rig.server.script(FakeEventServer.status(503, "7"), FakeEventServer.status(503, "999999"),
            FakeEventServer.status(500, null));
        rig.loop.start();

        rig.reconnect(seconds(7));
        rig.reconnect(seconds(30));
        rig.reconnect(seconds(4));

        assertThat(rig.server.awaitRequest(4)).isNotNull();
    }

    @Test
    void aRefusedBodyCancelsAtOnceAndIsAlreadyDone() throws Exception {
        StreamSession.Refusal refusal = new StreamSession.Refusal();
        AtomicBoolean cancelled = new AtomicBoolean();

        refusal.onSubscribe(new java.util.concurrent.Flow.Subscription() {
            @Override
            public void request(long n) {
                throw new AssertionError("a refused body asks for nothing");
            }

            @Override
            public void cancel() {
                cancelled.set(true);
            }
        });
        refusal.onNext(List.of());
        refusal.onError(new IllegalStateException("late"));
        refusal.onComplete();

        assertThat(cancelled).isTrue();
        assertThat(refusal.getBody().toCompletableFuture().isDone()).isTrue();
        assertThat(refusal.getBody().toCompletableFuture().get()).isNull();
    }

    @Test
    void aFailureWithoutACauseHasAKindAllTheSame() {
        assertThat(StreamSession.kind(null)).isEqualTo("unknown");
        assertThat(StreamSession.kind(new IllegalStateException())).isEqualTo("IllegalStateException");
    }

    private StreamSession session(StreamOrder order, AtomicInteger open) throws Exception {
        return session(order, order.begin().generation(), open);
    }

    private StreamSession session(StreamOrder order, long generation, AtomicInteger open)
            throws Exception {
        rig = FollowerRig.hue();
        freshness = new Freshness(seconds(30), rig.clock.ticker());
        StreamSession.Parts parts = new StreamSession.Parts(java.net.http.HttpClient.newHttpClient(),
            rig.server.eventsUri(), StreamSettings.defaults(),
            rig.environment(),
            order, new EventReader("hue"), freshness, () -> { }, open,
            FollowerRig.stream("hue", rig.server.eventsUri()), () -> { }, () -> { },
            tick -> { });
        return new StreamSession(parts, generation, null);
    }

    private static StreamOrder recording(List<StreamEvent> given) {
        return new StreamOrder(event -> {
            given.add(event);
            return StreamHandler.NOTHING;
        }, null);
    }

    private static String snapshot() {
        return Envelopes.snapshot("hue", RUN, 1, Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null"));
    }

    @Test
    void eventsThatArriveAfterTheConnectionEndedAreDropped() throws Exception {
        List<StreamEvent> given = new CopyOnWriteArrayList<>();
        StreamOrder order = recording(given);
        StreamSession session = session(order, new AtomicInteger());
        StreamSink sink = new StreamSink("hue", 1, false, order, new EventReader("hue"), session);
        session.finish(StreamSession.End.STOPPED, "stopped");

        sink.event(RUN + "-1", snapshot());

        assertThat(given).as("nothing was handed over").isEmpty();
        assertThat(session.finished()).isTrue();
    }

    @Test
    void aLateEventOfAnOldConnectionNeverReachesTheHandler() throws Exception {
        List<StreamEvent> given = new CopyOnWriteArrayList<>();
        StreamOrder order = recording(given);
        long old = order.begin().generation();
        StreamSink oldSink = new StreamSink("hue", old, false, order, new EventReader("hue"),
            session(order, old, new AtomicInteger()));
        oldSink.event(RUN + "-1", snapshot());
        order.begin();

        oldSink.event(RUN + "-2", Envelopes.state("hue", RUN, 2, "rooms/lounge", Envelopes.HUE_DARK, "null"));

        assertThat(given).as("only the snapshot was handed over").hasSize(1);
        assertThat(order.lastEventId()).isEqualTo(RUN + "-1");
    }

    @Test
    void catchingUpTwiceKeepsTheFirstTime() throws Exception {
        StreamSession session = session(new StreamOrder(event -> StreamHandler.NOTHING, null), new AtomicInteger());

        freshness.opened();
        long first = rig.clock.ticker().getAsLong();
        session.caughtUp();
        rig.clock.advance(seconds(5));
        session.caughtUp();
        assertThat(freshness.link()).isNotEqualTo(LinkState.OFFLINE);
        session.finish(StreamSession.End.STOPPED, "stopped");

        assertThat(session.run().caughtUpTick()).as("the session keeps the first moment").isEqualTo(first);
    }

    @Test
    void theIdleWatchIgnoresASilenceThatHasNotBegun() throws Exception {
        rig = FollowerRig.hue();
        AtomicBoolean idle = new AtomicBoolean();
        Freshness idleFreshness = new Freshness(seconds(30), rig.clock.ticker());
        IdleWatch watch = new IdleWatch(rig.environment(), idleFreshness, StreamSettings.defaults());
        watch.start(() -> idle.set(true));

        rig.scheduler.advance(seconds(100));
        assertThat(idle).as("no activity yet, so no silence to measure").isFalse();
        assertThat(rig.scheduler.failures()).as("and the check did not trip over the missing age").isEmpty();

        idleFreshness.opened();
        idleFreshness.activity();
        rig.scheduler.advance(seconds(44));
        assertThat(idle).as("one second short").isFalse();
        rig.scheduler.advance(seconds(1));
        assertThat(idle).isTrue();
    }
}
