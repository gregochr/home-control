package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The reconnect backoff doubles until a connection has stayed caught up for a minute, and a minute is a minute of the
 * monotonic ticker. Each test steps the wall clock by an hour, forwards or backwards, after the second connection has
 * caught up (a ticker coupled to the manual clock moves with {@code advance} and not with {@code jumpTo}), then
 * drops it exactly at, and one nanosecond before, the minute.
 */
class EventStreamLoopBackoffResetStepTest {

    private static final Duration SECOND = Duration.ofSeconds(1);
    private static final Duration MINUTE = Duration.ofSeconds(60);
    private static final Duration HOUR = Duration.ofHours(1);

    private final CountDownLatch release = new CountDownLatch(1);
    private MonitorRig m;

    @AfterEach
    void stop() {
        release.countDown();
        if (m != null) {
            m.close();
        }
    }

    static Stream<Duration> steps() {
        return Stream.of(HOUR, HOUR.negated());
    }

    /**
     * Connects, drops it, reconnects after the first backoff, lets that connection catch up, steps the wall clock,
     * lets the given time of ticker pass and drops it. Returns the wall-clock moment of the drop.
     */
    private Instant secondConnectionDroppedAfter(Duration caughtUpFor, Duration step) throws Exception {
        m = MonitorRig.createSteppable(1_000);
        FakeStream third = new FakeStream();
        FakeStream second = new FakeStream();
        FakeStream first = m.startOnline(MonitorRig.snapshot(), second, third);
        Instant start = m.rig.clock.instant();

        first.drop();
        m.loopWaiter.awaitUntilRecorded(start.plus(SECOND));
        m.rig.clock.advance(SECOND);
        second.awaitConnected();
        m.listener.awaitCount("cache", 2);
        m.rig.clock.jumpTo(m.rig.clock.instant().plus(step));
        m.rig.clock.advance(caughtUpFor);
        Instant droppedAt = m.rig.clock.instant();
        second.drop();
        return droppedAt;
    }

    /** A test moves the clock on being told, and the minute is counted from before anyone was. */
    @Test
    void aConnectionIsCaughtUpFromBeforeAnyoneIsToldOfIt() throws Exception {
        m = MonitorRig.createSteppable(1_000);
        FakeStream third = new FakeStream();
        FakeStream second = new FakeStream();
        FakeStream first = m.startOnline(MonitorRig.snapshot(), second, third);
        Instant start = m.rig.clock.instant();
        first.drop();
        m.loopWaiter.awaitUntilRecorded(start.plus(SECOND));
        CountDownLatch telling = new CountDownLatch(1);
        m.listener.blockNextCacheChange(telling, release);
        m.rig.clock.advance(SECOND);
        assertThat(telling.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();

        m.rig.clock.advance(MINUTE);
        release.countDown();
        m.listener.awaitCount("cache", 2);
        Instant droppedAt = m.rig.clock.instant();
        second.drop();

        m.loopWaiter.awaitUntilRecorded(droppedAt.plus(SECOND));
    }

    @ParameterizedTest
    @MethodSource("steps")
    void aConnectionCaughtUpForExactlyAMinuteOfTickerResetsTheBackoff(Duration step) throws Exception {
        Instant droppedAt = secondConnectionDroppedAfter(MINUTE, step);

        m.loopWaiter.awaitUntilRecorded(droppedAt.plus(SECOND));

        assertThat(m.loopWaiter.untils()).as("the wait went back to the first backoff, not the doubled one")
            .doesNotContain(droppedAt.plus(SECOND.multipliedBy(2)));
    }

    @ParameterizedTest
    @MethodSource("steps")
    void aConnectionCaughtUpForOneNanosecondLessThanAMinuteOfTickerDoesNotResetTheBackoff(Duration step)
            throws Exception {
        Instant droppedAt = secondConnectionDroppedAfter(MINUTE.minusNanos(1), step);

        m.loopWaiter.awaitUntilRecorded(droppedAt.plus(SECOND.multipliedBy(2)));

        assertThat(m.loopWaiter.untils()).as("the backoff was not reset").doesNotContain(droppedAt.plus(SECOND));
    }
}
