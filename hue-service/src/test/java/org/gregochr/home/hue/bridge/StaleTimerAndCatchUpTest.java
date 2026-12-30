package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The stale-stream timer raises no loss of its own, since the end of a stream that armed it has; and a catch-up does
 * not restore what was lost while its read was on the way, which the connection that follows every loss does
 * (ADR-0045).
 */
class StaleTimerAndCatchUpTest {

    private static final Duration SECOND = Duration.ofSeconds(1);

    private final CountDownLatch release = new CountDownLatch(1);
    private MonitorRig m;

    @BeforeEach
    void rig() throws Exception {
        m = MonitorRig.create(1_000);
        m.rig.fake.serveAlways(MonitorRig.BRIDGE, FakeBridge.json(200, MonitorRig.OK));
    }

    @AfterEach
    void stop() {
        release.countDown();
        m.close();
    }

    private String lastOfStream() {
        return m.listener.stream().get(m.listener.stream().size() - 1);
    }

    /** How a stream can end with the stale timer armed. */
    private enum Ending { AFTER_CATCHING_UP, NEVER_OPENED, NEVER_READ }

    @ParameterizedTest
    @EnumSource(Ending.class)
    void theLossIsSaidByTheTimeTheStaleTimerIsArmedAndTheTimerSaysNoOther(Ending ending) throws Exception {
        Instant start = m.rig.clock.instant();
        if (ending == Ending.AFTER_CATCHING_UP) {
            m.startOnline(MonitorRig.snapshot()).drop();
        } else {
            if (ending == Ending.NEVER_OPENED) {
                m.rig.fake.enqueueAt(FakeStream.PATH, FakeBridge.json(500, MonitorRig.OK));
            } else {
                m.rig.fake.enqueueAt(FakeStream.PATH, new FakeStream().reply());
                m.rig.fake.serveAlways(MonitorRig.RESOURCE, FakeBridge.json(500, MonitorRig.OK));
            }
            m.monitor.start();
        }
        m.loopWaiter.awaitUntilRecorded(start.plus(SECOND));
        assertThat(m.scheduler.pendingTasks()).as("probe, reconciliation and the stale-stream timer").isEqualTo(3);
        assertThat(lastOfStream()).isEqualTo("lost");
        List<String> before = m.listener.stream();

        m.health.streamStale(m.health.generation());

        assertThat(m.listener.stream()).isEqualTo(before);
    }

    @Test
    void theStaleTimerSaysOfflineAfterTheLossOfTheStreamThatArmedIt() {
        List<String> told = new ArrayList<>();
        BridgeHealth health = new BridgeHealth(new BridgeStatusListener() {
            @Override
            public void online(boolean online) {
                told.add("online:" + online);
            }

            @Override
            public void tlsFailed(boolean failed) {
            }

            @Override
            public void keyRejected(boolean rejected) {
            }

            @Override
            public void streamLost() {
                told.add("lost");
            }

            @Override
            public void cacheChanged(CacheView view) {
            }
        });
        BridgeKit.caughtUp(health);
        told.clear();

        health.streamLost();
        health.streamStale(health.generation());

        assertThat(told).containsExactly("lost", "online:false");
    }

    /** Brings up a second connection whose full read is held, with a third to follow it. */
    private FakeStream[] heldAtTheSecondRead() throws Exception {
        return heldAtTheSecondRead(MonitorRig.snapshot());
    }

    private FakeStream[] heldAtTheSecondRead(String read) throws Exception {
        FakeStream second = new FakeStream();
        FakeStream third = new FakeStream();
        Instant start = m.rig.clock.instant();
        FakeStream first = m.startOnline(MonitorRig.snapshot(), second, third);
        m.rig.fake.enqueueAt(MonitorRig.RESOURCE,
            FakeBridge.holdUntil(release, FakeBridge.json(200, read)));
        first.drop();
        m.loopWaiter.awaitUntilRecorded(start.plus(SECOND));
        m.rig.clock.advance(SECOND);
        m.rig.fake.awaitRequestsTo(MonitorRig.RESOURCE, 2);
        return new FakeStream[] {second, third};
    }

    @Test
    void theStaleTimerFiringWhileTheStreamIsBeingReadDoesNotKeepTheCatchUpFromBeingHeard() throws Exception {
        heldAtTheSecondRead();

        m.health.streamStale(m.health.generation());
        release.countDown();
        m.listener.awaitCount("online:true", 2);

        assertThat(lastOfStream()).isEqualTo("heard");
    }

    /** The brightness of the first light in the view told {@code index}th, from 0. */
    private double told(int index) {
        return m.listener.view(index).lights().get(0).dimming().brightness();
    }

    private long viewsTold() {
        return m.listener.log().stream().filter("cache"::equals).count();
    }

    @Test
    void aReadOnAConnectionThatEndedWhileItWasMadeIsStillShownAndNotStoodBy() throws Exception {
        String light = Fixtures.json(Fixtures.RESOURCES).path("data").valueStream()
            .filter(resource -> "light".equals(resource.path("type").asString())).findFirst().orElseThrow()
            .path("id").asString();
        heldAtTheSecondRead(MonitorRig.snapshotWithBrightness(light, 12.5));
        Instant now = m.rig.clock.instant();
        // the reconnect is forced a little later, as when the listener is slow to be told
        m.health.onForcedReconnect(() -> { });
        m.health.record(new BridgeResult.Unreachable<>(BridgeResult.Reason.CONNECT_REFUSED));

        release.countDown();
        m.loopWaiter.awaitUntilRecorded(now.plus(SECOND.multipliedBy(2)));

        assertThat(viewsTold()).isEqualTo(2);
        assertThat(told(1)).isEqualTo(12.5);
        assertThat(lastOfStream()).isEqualTo("lost");
    }

    @Test
    void aReadThatCatchesUpIsToldOnce() throws Exception {
        FakeStream second = heldAtTheSecondRead()[0];

        // counted while the read is held, so that the event cannot be pushed before the read's view is told
        int before = (int) viewsTold();
        release.countDown();
        m.listener.awaitCount("cache", before + 1);
        second.pushEvent(MonitorRig.brightnessEvent(m.cache.current().lights().get(0).id(), 3.5));
        m.listener.awaitCount("cache", before + 2);

        // that view itself, not the last: a read told twice would be there, with the event's still to come
        assertThat(told(before + 1)).as("the event's view follows the read's, told once").isEqualTo(3.5);
    }

    @Test
    void aLossWhileTheStreamIsBeingReadIsRestoredByTheConnectionThatFollowsIt() throws Exception {
        FakeStream[] streams = heldAtTheSecondRead();

        // as reconciliation says it, ahead of what it merges
        m.health.streamLost();
        release.countDown();
        m.listener.awaitCount("cache", 2);
        assertThat(lastOfStream()).as("the read may not have what was lost").isEqualTo("lost");

        // as reconciliation then does
        m.health.forceReconnect();
        streams[1].awaitConnected();
        m.listener.awaitCount("cache", 3);
        assertThat(lastOfStream()).isEqualTo("heard");
    }
}
