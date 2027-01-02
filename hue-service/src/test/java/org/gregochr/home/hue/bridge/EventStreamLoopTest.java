package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The event-stream loop against the fake bridge: the buffer-then-resync order, the catch-up, reconnects and the
 * backoff, on manual time. Nothing sleeps: the test waits on the fake's latches and the loop's parked waits.
 */
class EventStreamLoopTest {

    private static final Duration PATIENCE = TestPatience.NETWORK;
    private static final Duration SECOND = Duration.ofSeconds(1);

    private final CountDownLatch release = new CountDownLatch(1);
    private MonitorRig m;

    private void rig(int bufferSize) throws Exception {
        m = MonitorRig.create(bufferSize);
    }

    @AfterEach
    void stop() {
        release.countDown();
        if (m != null) {
            m.close();
        }
    }

    private void holdTheFirstReadThenServe(String held, String afterwards) {
        m.rig.fake.enqueueAt(MonitorRig.RESOURCE, FakeBridge.holdUntil(release, FakeBridge.json(200, held)));
        m.rig.fake.serveAlways(MonitorRig.RESOURCE, FakeBridge.json(200, afterwards));
    }

    @Test
    void aFirstConnectionThatFailsIsStillAnAttemptThatHasEnded() throws Exception {
        rig(1_000);
        m.rig.fake.serveAlways(FakeStream.PATH, FakeBridge.json(503, "{}"));

        m.monitor.start();

        assertThat(m.listener.awaitAttempt()).isTrue();
        assertThat(m.listener.log()).as("nothing was ever online").doesNotContain("online:true");
    }

    @Test
    void anEventPushedWhileTheGetIsHeldIsAppliedAfterTheGetAndWins() throws Exception {
        rig(1_000);
        FakeStream stream = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, stream.reply());
        holdTheFirstReadThenServe(MonitorRig.snapshot(), MonitorRig.snapshot());
        m.monitor.start();
        stream.awaitConnected();
        m.rig.fake.awaitRequestsTo(MonitorRig.RESOURCE, 1);

        stream.pushEvent(MonitorRig.brightnessEvent(FakeIds.LIGHT_1, 25.0));
        assertThat(m.monitor.loop().awaitBuffered(1, PATIENCE)).as("the event reached the buffer").isTrue();
        assertThat(m.listener.log()).as("nothing is applied or reported before the read").isEmpty();
        release.countDown();
        m.listener.awaitCount("online:true", 1);

        assertThat(m.brightness(FakeIds.LIGHT_1)).isEqualTo(25.0);
        assertThat(m.listener.log()).as("one cache batch, then online").containsExactly("cache", "online:true");
    }

    @Test
    void theFirstReportedViewAlreadyHoldsTheBufferedEvent() throws Exception {
        rig(1_000);
        FakeStream stream = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, stream.reply());
        holdTheFirstReadThenServe(MonitorRig.snapshot(), MonitorRig.snapshot());
        m.monitor.start();
        stream.awaitConnected();
        m.rig.fake.awaitRequestsTo(MonitorRig.RESOURCE, 1);
        stream.pushEvent(MonitorRig.brightnessEvent(FakeIds.LIGHT_1, 25.0));
        assertThat(m.monitor.loop().awaitBuffered(1, PATIENCE)).as("the events reached the buffer").isTrue();

        release.countDown();
        m.listener.awaitCount("online:true", 1);

        double reported = m.listener.lastView().lights().stream().filter(light -> light.id().equals(FakeIds.LIGHT_1))
            .findFirst().orElseThrow().dimming().brightness();
        assertThat(reported).isEqualTo(25.0);
    }

    @Test
    void anEventTheGetAlreadyIncludesIsHarmlessWhenReplayed() throws Exception {
        rig(1_000);
        FakeStream stream = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, stream.reply());
        String includesTheChange = MonitorRig.snapshotWithBrightness(FakeIds.LIGHT_1, 25.0);
        holdTheFirstReadThenServe(includesTheChange, includesTheChange);
        m.monitor.start();
        stream.awaitConnected();
        m.rig.fake.awaitRequestsTo(MonitorRig.RESOURCE, 1);
        stream.pushEvent(MonitorRig.brightnessEvent(FakeIds.LIGHT_1, 25.0));
        assertThat(m.monitor.loop().awaitBuffered(1, PATIENCE)).as("the events reached the buffer").isTrue();

        release.countDown();
        m.listener.awaitCount("online:true", 1);

        assertThat(m.brightness(FakeIds.LIGHT_1)).isEqualTo(25.0);
        assertThat(m.brightness(FakeIds.LIGHT_2)).isEqualTo(79.0);
        assertThat(m.cache.current().lights()).hasSize(6);
    }

    @Test
    void eventsBufferedInOrderConvergeOnTheLatestValue() throws Exception {
        rig(1_000);
        FakeStream stream = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, stream.reply());
        holdTheFirstReadThenServe(MonitorRig.snapshot(), MonitorRig.snapshot());
        m.monitor.start();
        stream.awaitConnected();
        m.rig.fake.awaitRequestsTo(MonitorRig.RESOURCE, 1);

        stream.pushEvent(MonitorRig.brightnessEvent(FakeIds.LIGHT_1, 10.0));
        stream.pushEvent(MonitorRig.brightnessEvent(FakeIds.LIGHT_1, 20.0));
        stream.pushEvent(MonitorRig.brightnessEvent(FakeIds.LIGHT_1, 30.0));
        assertThat(m.monitor.loop().awaitBuffered(3, PATIENCE)).as("the events reached the buffer").isTrue();
        release.countDown();
        m.listener.awaitCount("online:true", 1);

        assertThat(m.brightness(FakeIds.LIGHT_1)).isEqualTo(30.0);
    }

    @Test
    void liveEventsAreAppliedAfterTheCatchUpOneBatchEach() throws Exception {
        rig(1_000);
        FakeStream stream = m.startOnline(MonitorRig.snapshot());

        stream.pushEvent(MonitorRig.brightnessEvent(FakeIds.LIGHT_1, 25.0));
        m.listener.awaitCount("cache", 2);
        assertThat(m.brightness(FakeIds.LIGHT_1)).isEqualTo(25.0);

        stream.pushEvent(MonitorRig.brightnessEvent(FakeIds.LIGHT_1, 26.0));
        m.listener.awaitCount("cache", 3);
        assertThat(m.brightness(FakeIds.LIGHT_1)).isEqualTo(26.0);
        assertThat(m.listener.log()).containsExactly("cache", "online:true", "cache", "cache");
    }

    @Test
    void aBufferOverflowRestartsTheSequence() throws Exception {
        rig(3);
        FakeStream first = new FakeStream();
        FakeStream second = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, first.reply(), second.reply());
        holdTheFirstReadThenServe(MonitorRig.snapshot(), MonitorRig.snapshotWithBrightness(FakeIds.LIGHT_1, 40.0));
        Instant start = m.rig.clock.instant();
        m.monitor.start();
        first.awaitConnected();
        m.rig.fake.awaitRequestsTo(MonitorRig.RESOURCE, 1);

        for (int event = 0; event < 4; event++) {
            first.pushEvent(MonitorRig.brightnessEvent(FakeIds.LIGHT_1, 10.0 + event));
        }
        first.awaitClientGone();
        release.countDown();
        m.loopWaiter.awaitUntilRecorded(start.plus(SECOND));

        assertThat(m.listener.log()).as("not caught up: the buffer overflowed").isEmpty();
        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).hasSize(1);

        m.rig.clock.advance(SECOND);
        second.awaitConnected();
        m.listener.awaitCount("online:true", 1);

        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).hasSize(2);
        assertThat(m.rig.fake.requestsTo(MonitorRig.RESOURCE)).hasSize(2);
        assertThat(m.brightness(FakeIds.LIGHT_1)).as("the second read, none of the lost events").isEqualTo(40.0);
    }

    @Test
    void aBufferOfExactlyItsSizeDoesNotOverflow() throws Exception {
        rig(3);
        FakeStream stream = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, stream.reply());
        holdTheFirstReadThenServe(MonitorRig.snapshot(), MonitorRig.snapshot());
        m.monitor.start();
        stream.awaitConnected();
        m.rig.fake.awaitRequestsTo(MonitorRig.RESOURCE, 1);

        for (int event = 0; event < 3; event++) {
            stream.pushEvent(MonitorRig.brightnessEvent(FakeIds.LIGHT_1, 10.0 + event));
        }
        assertThat(m.monitor.loop().awaitBuffered(3, PATIENCE)).as("the events reached the buffer").isTrue();
        release.countDown();
        m.listener.awaitCount("online:true", 1);

        assertThat(m.brightness(FakeIds.LIGHT_1)).isEqualTo(12.0);
    }

    @Test
    void aDroppedConnectionReconnectsAfterTheBackoffAndResyncs() throws Exception {
        rig(1_000);
        FakeStream second = new FakeStream();
        FakeStream first = m.startOnline(MonitorRig.snapshot(), second);
        m.rig.fake.serveAlways(MonitorRig.RESOURCE,
            FakeBridge.json(200, MonitorRig.snapshotWithBrightness(FakeIds.LIGHT_1, 40.0)));
        Instant dropped = m.rig.clock.instant();

        first.drop();
        m.loopWaiter.awaitUntilRecorded(dropped.plus(SECOND));
        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).as("it waits out the backoff").hasSize(1);
        m.rig.clock.advance(SECOND);
        second.awaitConnected();
        m.listener.awaitCount("cache", 2);

        assertThat(m.rig.fake.requestsTo(MonitorRig.RESOURCE)).as("resynced").hasSize(2);
        assertThat(m.brightness(FakeIds.LIGHT_1)).isEqualTo(40.0);
    }

    @Test
    void aConnectionCutMidBodyReconnectsLikeADropAndIsNotYetAHardFailure() throws Exception {
        rig(1_000);
        FakeStream second = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, FakeBridge.cutOffMidBody(), second.reply());
        m.rig.fake.serveAlways(MonitorRig.RESOURCE, FakeBridge.json(200, MonitorRig.snapshot()));
        Instant start = m.rig.clock.instant();

        m.monitor.start();
        m.loopWaiter.awaitUntilRecorded(start.plus(SECOND));
        m.rig.clock.advance(SECOND);
        second.awaitConnected();
        m.listener.awaitCount("online:true", 1);

        assertThat(m.listener.log()).doesNotContain("online:false");
    }

    @Test
    void aStreamThatEndsWhileTheGetIsHeldStartsOver() throws Exception {
        rig(1_000);
        FakeStream first = new FakeStream();
        FakeStream second = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, first.reply(), second.reply());
        holdTheFirstReadThenServe(MonitorRig.snapshot(), MonitorRig.snapshot());
        Instant start = m.rig.clock.instant();
        m.monitor.start();
        first.awaitConnected();
        m.rig.fake.awaitRequestsTo(MonitorRig.RESOURCE, 1);

        first.drop();
        assertThat(m.monitor.loop().awaitStreamEnded(PATIENCE)).isTrue();
        release.countDown();
        m.loopWaiter.awaitUntilRecorded(start.plus(SECOND));

        assertThat(m.listener.log()).as("never caught up on a dead stream").isEmpty();
        m.rig.clock.advance(SECOND);
        second.awaitConnected();
        m.listener.awaitCount("online:true", 1);
    }

    @Test
    void aBridgeThatIsStillBootingIsRetriedAfterTheBackoff() throws Exception {
        rig(1_000);
        FakeStream second = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, FakeBridge.json(503, ""), second.reply());
        m.rig.fake.serveAlways(MonitorRig.RESOURCE, FakeBridge.json(200, MonitorRig.snapshot()));
        Instant start = m.rig.clock.instant();

        m.monitor.start();
        m.loopWaiter.awaitUntilRecorded(start.plus(SECOND));
        assertThat(m.rig.fake.requestsTo(MonitorRig.RESOURCE)).as("no read before the stream is open").isEmpty();
        m.rig.clock.advance(SECOND);
        m.listener.awaitCount("online:true", 1);

        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).hasSize(2);
    }

    @Test
    void aFailedFullReadClosesTheStreamAndRetriesAfterTheBackoff() throws Exception {
        rig(1_000);
        FakeStream first = new FakeStream();
        FakeStream second = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, first.reply(), second.reply());
        m.rig.fake.enqueueAt(MonitorRig.RESOURCE, FakeBridge.json(500, ""));
        m.rig.fake.serveAlways(MonitorRig.RESOURCE, FakeBridge.json(200, MonitorRig.snapshot()));
        Instant start = m.rig.clock.instant();

        m.monitor.start();
        first.awaitClientGone();
        m.loopWaiter.awaitUntilRecorded(start.plus(SECOND));
        m.rig.clock.advance(SECOND);
        m.listener.awaitCount("online:true", 1);

        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).hasSize(2);
    }

    @Test
    void theBackoffDoublesWhileConnectionsDropBeforeBeingCaughtUpForAMinute() throws Exception {
        rig(1_000);
        FakeStream third = new FakeStream();
        FakeStream second = new FakeStream();
        FakeStream first = m.startOnline(MonitorRig.snapshot(), second, third);
        Instant start = m.rig.clock.instant();

        first.drop();
        m.loopWaiter.awaitUntilRecorded(start.plus(SECOND));
        m.rig.clock.advance(SECOND);
        second.awaitConnected();
        m.listener.awaitCount("cache", 2);
        second.drop();

        m.loopWaiter.awaitUntilRecorded(start.plus(SECOND).plus(SECOND.multipliedBy(2)));
        m.rig.clock.advance(SECOND.multipliedBy(2));
        third.awaitConnected();

        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).as("three connections").hasSize(3);
        assertThat(m.loopWaiter.untils()).as("the second wait was 2 s, not the first backoff again")
            .doesNotContain(start.plus(SECOND).plus(SECOND));
    }

    @Test
    void theBackoffResetsAfterACaughtUpMinute() throws Exception {
        rig(1_000);
        FakeStream third = new FakeStream();
        FakeStream second = new FakeStream();
        FakeStream first = m.startOnline(MonitorRig.snapshot(), second, third);
        Instant start = m.rig.clock.instant();

        first.drop();
        m.loopWaiter.awaitUntilRecorded(start.plus(SECOND));
        m.rig.clock.advance(SECOND);
        second.awaitConnected();
        m.listener.awaitCount("cache", 2);
        m.rig.clock.advance(Duration.ofSeconds(60));
        Instant secondDropped = m.rig.clock.instant();
        second.drop();

        m.loopWaiter.awaitUntilRecorded(secondDropped.plus(SECOND));
        m.rig.clock.advance(SECOND);
        third.awaitConnected();

        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).as("three connections").hasSize(3);
        assertThat(m.loopWaiter.untils()).as("the wait went back to the first backoff, not the doubled one")
            .doesNotContain(secondDropped.plus(SECOND.multipliedBy(2)));
    }

    @Test
    void aConnectionCaughtUpForLessThanAMinuteDoesNotResetTheBackoff() throws Exception {
        rig(1_000);
        FakeStream third = new FakeStream();
        FakeStream second = new FakeStream();
        FakeStream first = m.startOnline(MonitorRig.snapshot(), second, third);
        Instant start = m.rig.clock.instant();

        first.drop();
        m.loopWaiter.awaitUntilRecorded(start.plus(SECOND));
        m.rig.clock.advance(SECOND);
        second.awaitConnected();
        m.listener.awaitCount("cache", 2);
        m.rig.clock.advance(Duration.ofSeconds(59));
        Instant secondDropped = m.rig.clock.instant();
        second.drop();

        m.loopWaiter.awaitUntilRecorded(secondDropped.plus(SECOND.multipliedBy(2)));
        m.rig.clock.advance(SECOND.multipliedBy(2));
        third.awaitConnected();

        assertThat(m.rig.fake.requestsTo(FakeStream.PATH)).as("three connections").hasSize(3);
        assertThat(m.loopWaiter.untils()).as("the backoff was not reset")
            .doesNotContain(secondDropped.plus(SECOND));
    }

    @Test
    void anUnexpectedFailureInsideAConnectionIsLoggedByClassOnlyAndRetried() throws Exception {
        rig(1_000);
        try (LogCapture log = LogCapture.of(EventStreamLoop.class)) {
            FakeStream second = new FakeStream();
            m.rig.fake.enqueueAt(FakeStream.PATH, new FakeStream().reply(), second.reply());
            m.rig.fake.serveAlways(MonitorRig.RESOURCE, FakeBridge.json(200, MonitorRig.snapshot()));
            m.loopWaiter.failNextWait(new IllegalStateException("secret detail"));
            Instant start = m.rig.clock.instant();

            m.monitor.start();
            m.loopWaiter.awaitUntilRecorded(start.plus(SECOND));
            m.rig.clock.advance(SECOND);
            m.listener.awaitCount("cache", 2);

            assertThat(log.everything()).anyMatch(line -> line.contains("IllegalStateException"))
                .noneMatch(line -> line.contains("secret detail"));
        }
    }

    @Test
    void aStreamThatIsNotCaughtUpAgainWithinTheMaximumBackoffReportsOfflineAndTheCatchUpReportsOnline()
            throws Exception {
        rig(1_000);
        FakeStream second = new FakeStream();
        FakeStream first = m.startOnline(MonitorRig.snapshot());
        m.rig.fake.enqueueAt(FakeStream.PATH, FakeBridge.holdUntil(release, second.reply()));
        m.rig.fake.serveAlways(MonitorRig.BRIDGE, FakeBridge.json(200, MonitorRig.OK));
        Instant dropped = m.rig.clock.instant();

        first.drop();
        m.loopWaiter.awaitUntilRecorded(dropped.plus(SECOND));
        assertThat(m.scheduler.pendingTasks()).as("probe, reconciliation and the stale-stream timer").isEqualTo(3);
        Ticks.advanceAndAwait(m, Duration.ofSeconds(59));
        assertThat(m.listener.log()).as("not yet").containsExactly("cache", "online:true");
        Ticks.advanceAndAwait(m, SECOND);

        assertThat(m.listener.log()).containsExactly("cache", "online:true", "online:false");
        release.countDown();
        second.awaitConnected();
        m.listener.awaitCount("online:true", 2);
        assertThat(m.listener.log()).containsExactly("cache", "online:true", "online:false", "cache", "online:true");
        assertThat(m.scheduler.pendingTasks()).as("the catch-up disarmed the timer").isEqualTo(2);
    }

    @Test
    void aCatchUpWithinTheMaximumBackoffDisarmsTheStaleStreamTimer() throws Exception {
        rig(1_000);
        FakeStream second = new FakeStream();
        FakeStream first = m.startOnline(MonitorRig.snapshot(), second);
        Instant dropped = m.rig.clock.instant();

        first.drop();
        m.loopWaiter.awaitUntilRecorded(dropped.plus(SECOND));
        assertThat(m.scheduler.pendingTasks()).isEqualTo(3);
        m.rig.clock.advance(SECOND);
        second.awaitConnected();
        m.listener.awaitCount("cache", 2);

        assertThat(m.scheduler.pendingTasks()).isEqualTo(2);
        assertThat(m.listener.log()).containsExactly("cache", "online:true", "cache");
    }

    @Test
    void aFailedReconnectDoesNotArmASecondStaleTimer() throws Exception {
        rig(1_000);
        FakeStream first = m.startOnline(MonitorRig.snapshot());
        Instant dropped = m.rig.clock.instant();
        first.drop();
        m.loopWaiter.awaitUntilRecorded(dropped.plus(SECOND));

        m.rig.clock.advance(SECOND);
        m.rig.fake.awaitRequestsTo(FakeStream.PATH, 2);
        m.loopWaiter.awaitUntilRecorded(dropped.plus(SECOND).plus(SECOND.multipliedBy(2)));

        assertThat(m.scheduler.pendingTasks()).as("still one stale timer").isEqualTo(3);
    }

    @Test
    void anInterruptThatIsNotACloseIsLoggedAsAWarningAndEndsTheLoop() throws Exception {
        rig(1_000);
        m.startOnline(MonitorRig.snapshot());
        Thread loop = Thread.getAllStackTraces().keySet().stream()
            .filter(thread -> "hue-events".equals(thread.getName())).findFirst().orElseThrow();
        try (LogCapture log = LogCapture.of(EventStreamLoop.class)) {
            loop.interrupt();
            loop.join(PATIENCE);

            assertThat(loop.isAlive()).isFalse();
            assertThat(log.everything()).anyMatch(line -> line.contains("interrupted by something other"));
        }
    }

    @Test
    void theLoopThreadIsAPlatformThreadNamedHueEvents() throws Exception {
        rig(1_000);
        FakeStream stream = m.startOnline(MonitorRig.snapshot());

        Thread loop = Thread.getAllStackTraces().keySet().stream()
            .filter(thread -> "hue-events".equals(thread.getName())).findFirst().orElseThrow();

        assertThat(loop.isVirtual()).isFalse();
        assertThat(m.monitor.loop().isAlive()).isTrue();
        assertThat(stream).isNotNull();
    }
}
