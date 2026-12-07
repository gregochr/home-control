package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The corners of the loop: a reconnect forced at each point of a connection, a live batch too big for the buffer,
 * and a shutdown that the thread cannot keep within the join bound.
 */
class EventStreamLoopEdgesTest {

    private static final Duration SECOND = Duration.ofSeconds(1);

    private final CountDownLatch release = new CountDownLatch(1);
    private MonitorRig m;

    @AfterEach
    void stop() {
        release.countDown();
        if (m != null) {
            m.close();
        }
    }

    @Test
    void aReconnectForcedWhileTheStreamIsBeingOpenedIsHonouredAtOnceWithNoBackoff() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream second = new FakeStream();
        FakeStream third = new FakeStream();
        m.startOnline(MonitorRig.snapshot());
        m.rig.fake.enqueueAt(FakeStream.PATH, FakeBridge.holdUntil(release, second.reply()), third.reply());
        m.health.record(new Unreachable<>(Reason.CONNECT_REFUSED));
        m.rig.fake.awaitRequestsTo(FakeStream.PATH, 2);

        m.health.caughtUp();
        m.health.record(new Unreachable<>(Reason.CONNECT_REFUSED));
        release.countDown();

        third.awaitConnected();
        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).hasSize(3);
    }

    @Test
    void aReconnectForcedWhileTheGetIsHeldDiscardsThatReadAndStartsAgain() throws Exception {
        m = MonitorRig.create(1_000);
        FakeStream first = new FakeStream();
        FakeStream second = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, first.reply(), second.reply());
        m.rig.fake.enqueueAt(MonitorRig.RESOURCE,
            FakeBridge.holdUntil(release, FakeBridge.json(200, MonitorRig.snapshot())));
        m.rig.fake.serveAlways(MonitorRig.RESOURCE,
            FakeBridge.json(200, MonitorRig.snapshotWithBrightness(FakeIds.LIGHT_1, 40.0)));
        m.monitor.start();
        m.rig.fake.awaitRequestsTo(MonitorRig.RESOURCE, 1);

        m.health.caughtUp();
        m.health.record(new Unreachable<>(Reason.CONNECT_REFUSED));
        release.countDown();
        second.awaitConnected();
        m.listener.awaitCount("online:true", 2);

        assertThat(m.listener.log()).as("the first read was never applied")
            .containsExactly("online:true", "online:false", "cache", "online:true");
        assertThat(m.brightness(FakeIds.LIGHT_1)).isEqualTo(40.0);
    }

    @Test
    void aLiveBatchLargerThanTheBufferRestartsTheConnection() throws Exception {
        m = MonitorRig.create(3);
        FakeStream second = new FakeStream();
        FakeStream first = m.startOnline(MonitorRig.snapshotWithBrightness(FakeIds.LIGHT_2, 33.0), second);
        Instant start = m.rig.clock.instant();
        String resource = "{\"id\":\"" + FakeIds.LIGHT_1 + "\",\"type\":\"light\",\"dimming\":{\"brightness\":1.0}}";

        first.pushEvent("[{\"type\":\"update\",\"data\":[" + resource + "," + resource + "," + resource + ","
            + resource + "]}]");
        first.awaitClientGone();
        m.loopWaiter.awaitUntilRecorded(start.plus(SECOND));
        m.rig.clock.advance(SECOND);
        second.awaitConnected();
        m.listener.awaitCount("cache", 2);

        assertThat(m.brightness(FakeIds.LIGHT_1)).as("the oversized batch was not applied").isEqualTo(80.0);
    }

    @Test
    void aThreadThatCannotBeStoppedWithinTheJoinBoundIsLoggedAndLeftToFinish() throws Exception {
        StreamSettings quick = new StreamSettings(1_000, SECOND, Duration.ofSeconds(60), Duration.ofSeconds(60),
            MonitorRig.SLICE, Duration.ofSeconds(60), Duration.ofMillis(50));
        m = MonitorRig.create(new MonitorSettings(quick, Duration.ofSeconds(30), Duration.ofMinutes(5)));
        CountDownLatch inListener = new CountDownLatch(1);
        m.listener.blockNextCacheChange(inListener, release);
        FakeStream stream = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, stream.reply());
        m.rig.fake.serveAlways(MonitorRig.RESOURCE, FakeBridge.json(200, MonitorRig.snapshot()));
        m.monitor.start();
        assertThat(inListener.await(TestPatience.NETWORK_SECONDS, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        try (LogCapture log = LogCapture.of(EventStreamLoop.class)) {
            m.monitor.close();

            assertThat(log.everything()).anyMatch(line -> line.contains("did not stop within"));
        }
        assertThat(m.monitor.loop().isAlive()).as("still stuck in the listener").isTrue();
        release.countDown();
    }

    @Test
    void aCallerInterruptedWhileClosingKeepsItsInterruptFlag() throws Exception {
        StreamSettings quick = new StreamSettings(1_000, SECOND, Duration.ofSeconds(60), Duration.ofSeconds(60),
            MonitorRig.SLICE, Duration.ofSeconds(60), Duration.ofSeconds(30));
        m = MonitorRig.create(new MonitorSettings(quick, Duration.ofSeconds(30), Duration.ofMinutes(5)));
        CountDownLatch inListener = new CountDownLatch(1);
        m.listener.blockNextCacheChange(inListener, release);
        m.rig.fake.enqueueAt(FakeStream.PATH, new FakeStream().reply());
        m.rig.fake.serveAlways(MonitorRig.RESOURCE, FakeBridge.json(200, MonitorRig.snapshot()));
        m.monitor.start();
        assertThat(inListener.await(TestPatience.NETWORK_SECONDS, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        Thread.currentThread().interrupt();
        m.monitor.close();

        assertThat(Thread.interrupted()).as("the flag was restored").isTrue();
        release.countDown();
    }

    @Test
    void theTestHooksAnswerFalseBeforeAnyConnectionExists() throws Exception {
        m = MonitorRig.create(1_000);

        assertThat(m.monitor.loop().awaitBuffered(1, Duration.ZERO)).isFalse();
        assertThat(m.monitor.loop().awaitStreamEnded(Duration.ZERO)).isFalse();
    }
}
