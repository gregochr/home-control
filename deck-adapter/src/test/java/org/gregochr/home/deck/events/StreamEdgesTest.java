package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.deck.testing.Envelopes;
import org.gregochr.home.deck.testing.FakeEventServer;
import org.gregochr.home.deck.testing.LogCapture;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The corners of the loop, the session, the sink and the idle watch that the main scenarios do not reach. */
class StreamEdgesTest {

    private static final String RUN = "run1";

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

    @Test
    void aLoopCannotBeStartedTwice() throws Exception {
        rig = StreamRig.hue();
        rig.loop.start();

        assertThatThrownBy(rig.loop::start).isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("hue").hasMessageContaining("already started");
    }

    @Test
    void aLoopThatNeverStartedIsHealthyAndClosesQuietly() throws Exception {
        rig = StreamRig.hue();

        assertThat(rig.liveness.evaluate().healthy()).isTrue();
        rig.loop.close();
        rig.loop.close();
        assertThat(rig.liveness.evaluate().healthy()).isTrue();
        assertThat(rig.server.requests()).isEmpty();
    }

    @Test
    void aStoppedLoopIsHealthyHoweverLongItIsLeft() throws Exception {
        rig = StreamRig.hue();
        rig.loop.start();
        rig.server.awaitConnection(1);
        rig.loop.close();

        rig.scheduler.advance(seconds(600));

        assertThat(rig.liveness.evaluate().healthy()).isTrue();
    }

    @Test
    void aCloseWhoseCallerIsInterruptedStillReleasesTheClient() throws Exception {
        rig = StreamRig.hue();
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
            rig = StreamRig.hue();
            rig.server.script(FakeEventServer.status(500, null));
            rig.loop.start();
            rig.waiter.awaitUntilRecorded(rig.clock.instant().plus(seconds(1)));

            Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().equals("deck-events-hue")).forEach(Thread::interrupt);

            StreamRig.until("the warning", () -> log.messages().stream()
                .anyMatch(message -> message.contains("interrupted by something other than a close")));
        }
    }

    @Test
    void anAddressTheClientRefusesIsABackoffAndNotACrash() throws Exception {
        try (LogCapture log = new LogCapture()) {
            rig = new StreamRig(ServiceName.HUE, StreamRig.settings(Duration.ofMillis(300), 1_048_576L, 1_000),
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
            seconds(2), seconds(120), 1_048_576L, 1_000);
        rig = new StreamRig(ServiceName.HUE, sliced);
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
    void aRetryAfterThatIsNotAShortNumberIsIgnored() throws Exception {
        rig = StreamRig.hue();
        rig.server.script(FakeEventServer.status(503, "tomorrow"), FakeEventServer.status(503, "1234567"));
        rig.loop.start();

        rig.reconnect(seconds(1));
        rig.reconnect(seconds(2));

        assertThat(rig.server.awaitRequest(3)).isNotNull();
    }

    @Test
    void aFailureWithoutACauseHasAKindAllTheSame() {
        assertThat(StreamSession.kind(null)).isEqualTo("unknown");
        assertThat(StreamSession.kind(new IllegalStateException())).isEqualTo("IllegalStateException");
    }

    private StreamSession session(StreamApplier applier, Freshness freshness, AtomicInteger open)
            throws Exception {
        rig = StreamRig.hue();
        StreamSession.Parts parts = new StreamSession.Parts(java.net.http.HttpClient.newHttpClient(),
            rig.server.eventsUri(), StreamSettings.defaults(),
            new StreamEnvironment(rig.clock, rig.scheduler, rig.waiter, new FixedRandom(0.5), rig.liveness),
            applier, new EnvelopeDecoder(ServiceName.HUE), freshness, () -> { }, open, ServiceName.HUE);
        return new StreamSession(parts, applier.begin(false), null);
    }

    @Test
    void eventsThatArriveAfterTheConnectionEndedAreDropped() throws Exception {
        Mirror mirror = new Mirror(ServiceName.HUE, 10, changed -> { });
        StreamApplier applier = new StreamApplier(ServiceName.HUE, mirror);
        StreamSession session = session(applier, new Freshness(seconds(30)), new AtomicInteger());
        StreamSink sink = new StreamSink(ServiceName.HUE, 1, false, applier, new EnvelopeDecoder(ServiceName.HUE),
            session);
        session.finish(StreamSession.End.STOPPED, "stopped");

        sink.event(RUN + "-1", Envelopes.snapshot("hue", RUN, 1,
            Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null")));

        assertThat(mirror.epoch()).as("nothing was applied").isNull();
        assertThat(session.finished()).isTrue();
    }

    @Test
    void catchingUpTwiceKeepsTheFirstTime() throws Exception {
        Freshness freshness = new Freshness(seconds(30));
        StreamSession session = session(new StreamApplier(ServiceName.HUE,
            new Mirror(ServiceName.HUE, 10, changed -> { })), freshness, new AtomicInteger());

        freshness.opened(rig.clock.instant());
        session.caughtUp();
        rig.clock.advance(seconds(5));
        session.caughtUp();

        assertThat(freshness.link(rig.clock.instant())).isNotEqualTo(LinkState.OFFLINE);
    }

    @Test
    void theIdleWatchIgnoresASilenceThatHasNotBegun() throws Exception {
        rig = StreamRig.hue();
        AtomicBoolean idle = new AtomicBoolean();
        Freshness freshness = new Freshness(seconds(30));
        IdleWatch watch = new IdleWatch(new StreamEnvironment(rig.clock, rig.scheduler, rig.waiter,
            new FixedRandom(0.5), rig.liveness), freshness, StreamSettings.defaults());
        watch.start(() -> idle.set(true));

        rig.scheduler.advance(seconds(100));
        assertThat(idle).as("no activity yet, so no silence to measure").isFalse();

        freshness.opened(rig.clock.instant());
        freshness.activity(rig.clock.instant());
        rig.scheduler.advance(seconds(44));
        assertThat(idle).as("one second short").isFalse();
        rig.scheduler.advance(seconds(1));
        assertThat(idle).isTrue();
    }
}
