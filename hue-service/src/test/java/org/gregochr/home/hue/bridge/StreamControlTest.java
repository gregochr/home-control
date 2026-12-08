package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The loop's shared state: progress, stop, forced reconnect and the pause. */
class StreamControlTest {

    private static final Duration SLICE = Duration.ofSeconds(10);

    private final ManualClock clock = new ManualClock();
    private final ParkingWaiter parking = new ParkingWaiter(clock);
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach
    void stop() {
        executor.shutdownNow();
    }

    @Test
    void idleCountsFromTheLastProgress() {
        StreamControl control = new StreamControl(clock, parking);
        assertThat(control.idle()).isZero();

        clock.advance(Duration.ofSeconds(61));
        assertThat(control.idle()).isEqualTo(Duration.ofSeconds(61));

        control.touch();
        assertThat(control.idle()).isZero();
    }

    @Test
    void aForcedReconnectIsTakenOnceAndRunsTheAttachedAbort() {
        StreamControl control = new StreamControl(clock, parking);
        AtomicInteger aborts = new AtomicInteger();
        control.attach(aborts::incrementAndGet);

        control.force();

        assertThat(aborts).hasValue(1);
        assertThat(control.takeForced()).isTrue();
        assertThat(control.takeForced()).isFalse();
    }

    @Test
    void aStopRunsTheAttachedAbortAndIsSticky() {
        StreamControl control = new StreamControl(clock, parking);
        AtomicInteger aborts = new AtomicInteger();
        control.attach(aborts::incrementAndGet);

        control.stop();

        assertThat(aborts).hasValue(1);
        assertThat(control.stopped()).isTrue();
    }

    @Test
    void aDetachedAbortIsNotRun() {
        StreamControl control = new StreamControl(clock, parking);
        AtomicInteger aborts = new AtomicInteger();
        control.attach(aborts::incrementAndGet);
        control.detach();

        control.force();
        control.stop();

        assertThat(aborts).hasValue(0);
    }

    @Test
    void aPauseEndsWhenTheClockReachesItsMoment() throws Exception {
        StreamControl control = new StreamControl(clock, parking);
        Instant until = clock.instant().plusSeconds(3);
        Future<?> paused = executor.submit(() -> {
            control.pause(until, SLICE);
            return null;
        });
        parking.awaitUntilRecorded(until);
        assertThat(paused).as("the pause holds until the moment").isNotDone();

        clock.advance(Duration.ofSeconds(3));

        paused.get(TestPatience.SECONDS, TimeUnit.SECONDS);
        assertThat(paused.state()).isEqualTo(Future.State.SUCCESS);
        assertThat(clock.instant()).as("it ended because the clock reached the moment").isEqualTo(until);
    }

    @Test
    void aPauseRecordsProgressEverySliceAndWaitsNoLongerThanTheSlice() throws Exception {
        StreamControl control = new StreamControl(clock, parking);
        Instant start = clock.instant();
        Future<?> paused = executor.submit(() -> {
            control.pause(start.plusSeconds(25), SLICE);
            return null;
        });
        parking.awaitUntilRecorded(start.plusSeconds(10));
        assertThat(control.idle()).isZero();

        clock.advance(Duration.ofSeconds(10));
        parking.awaitUntilRecorded(start.plusSeconds(20));
        assertThat(control.idle()).as("progress was recorded at the 10 s mark").isZero();

        clock.advance(Duration.ofSeconds(10));
        parking.awaitUntilRecorded(start.plusSeconds(25));
        clock.advance(Duration.ofSeconds(5));

        paused.get(TestPatience.SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void aPauseEndsAtOnceOnAForcedReconnect() throws Exception {
        StreamControl control = new StreamControl(clock, parking);
        Instant until = clock.instant().plusSeconds(3);
        Future<?> paused = executor.submit(() -> {
            control.pause(until, SLICE);
            return null;
        });
        parking.awaitUntilRecorded(until);

        control.force();

        paused.get(TestPatience.SECONDS, TimeUnit.SECONDS);
        assertThat(clock.instant()).isBefore(until);
    }

    @Test
    void aPauseEndsAtOnceOnAStop() throws Exception {
        StreamControl control = new StreamControl(clock, parking);
        Instant until = clock.instant().plusSeconds(3);
        Future<?> paused = executor.submit(() -> {
            control.pause(until, SLICE);
            return null;
        });
        parking.awaitUntilRecorded(until);
        assertThat(paused).as("the pause holds until something ends it").isNotDone();

        control.stop();

        paused.get(TestPatience.SECONDS, TimeUnit.SECONDS);
        assertThat(paused.state()).isEqualTo(Future.State.SUCCESS);
        assertThat(clock.instant()).as("it ended before its moment").isBefore(until);
    }

    @Test
    void aPauseDoesNotStartWhenAlreadyStoppedOrForced() throws Exception {
        StreamControl stopped = new StreamControl(clock, parking);
        stopped.stop();
        StreamControl forced = new StreamControl(clock, parking);
        forced.force();

        stopped.pause(clock.instant().plusSeconds(3), SLICE);
        forced.pause(clock.instant().plusSeconds(3), SLICE);

        assertThat(parking.entries()).isZero();
    }

    // ---- the stale-stream timer ----

    private static ScheduledHandle counting(AtomicInteger starts, AtomicInteger cancels) {
        starts.incrementAndGet();
        return cancels::incrementAndGet;
    }

    @Test
    void theStaleTimerIsArmedOnceAndALaterArmKeepsTheFirst() {
        StreamControl control = new StreamControl(clock, parking);
        AtomicInteger starts = new AtomicInteger();
        AtomicInteger cancels = new AtomicInteger();

        control.armStale(() -> counting(starts, cancels));
        control.armStale(() -> counting(starts, cancels));

        assertThat(starts).hasValue(1);
        assertThat(cancels).hasValue(0);
    }

    @Test
    void disarmingCancelsTheTimerOnceAndAllowsAnotherToBeArmed() {
        StreamControl control = new StreamControl(clock, parking);
        AtomicInteger starts = new AtomicInteger();
        AtomicInteger cancels = new AtomicInteger();
        control.armStale(() -> counting(starts, cancels));

        control.disarmStale();
        control.disarmStale();
        control.armStale(() -> counting(starts, cancels));

        assertThat(cancels).hasValue(1);
        assertThat(starts).hasValue(2);
    }

    @Test
    void aStopCancelsTheStaleTimerAndNoneIsArmedAfterIt() {
        StreamControl control = new StreamControl(clock, parking);
        AtomicInteger starts = new AtomicInteger();
        AtomicInteger cancels = new AtomicInteger();
        control.armStale(() -> counting(starts, cancels));

        control.stop();
        control.armStale(() -> counting(starts, cancels));

        assertThat(cancels).hasValue(1);
        assertThat(starts).hasValue(1);
    }
}
