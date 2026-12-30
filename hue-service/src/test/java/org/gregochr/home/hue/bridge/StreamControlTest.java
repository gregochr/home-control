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
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The loop's shared state: progress, stop, forced reconnect and the pause. */
class StreamControlTest {

    private static final Duration SLICE = Duration.ofSeconds(10);

    /** Waits that have begun by the time a pause has surely gone round its loop again, with the clock unmoved. */
    private static final int WENT_ROUND_AGAIN = 3;

    private final ManualClock clock = new ManualClock();
    private final ParkingWaiter parking = new ParkingWaiter(clock);
    private final CountingWaiter waiter = new CountingWaiter(parking);
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach
    void stop() {
        executor.shutdownNow();
    }

    /** Runs a pause on its own thread and tells the waiter when it ends, so that an early end is seen at once. */
    private Future<?> pausing(StreamControl control, Deadline until, Duration slice) {
        return executor.submit(() -> {
            try {
                control.pause(until, slice);
            } finally {
                waiter.finished();
            }
            return null;
        });
    }

    /**
     * Waits until the pause has been round its loop again with the clock where it was, which only a pause that is
     * still waiting for its moment does: one that returned early ends the thread first, and this fails, every time.
     */
    private void awaitStillWaiting(Future<?> paused) throws InterruptedException {
        assertThat(waiter.awaitCalls(WENT_ROUND_AGAIN)).as("the pause went round again before its moment")
            .isGreaterThanOrEqualTo(WENT_ROUND_AGAIN);
        assertThat(paused.isDone()).as("the pause holds until something ends it").isFalse();
    }

    @Test
    void idleCountsFromTheLastProgress() {
        StreamControl control = new StreamControl(clock.ticker(), waiter);
        assertThat(control.idle()).isZero();

        clock.advance(Duration.ofSeconds(61));
        assertThat(control.idle()).isEqualTo(Duration.ofSeconds(61));

        control.touch();
        assertThat(control.idle()).isZero();
    }

    @Test
    void aForcedReconnectIsTakenOnceAndRunsTheAttachedAbort() {
        StreamControl control = new StreamControl(clock.ticker(), waiter);
        AtomicInteger aborts = new AtomicInteger();
        control.attach(aborts::incrementAndGet);

        control.force();

        assertThat(aborts).hasValue(1);
        assertThat(control.takeForced()).isTrue();
        assertThat(control.takeForced()).isFalse();
    }

    @Test
    void aStopRunsTheAttachedAbortAndIsSticky() {
        StreamControl control = new StreamControl(clock.ticker(), waiter);
        AtomicInteger aborts = new AtomicInteger();
        control.attach(aborts::incrementAndGet);

        control.stop();

        assertThat(aborts).hasValue(1);
        assertThat(control.stopped()).isTrue();
    }

    @Test
    void aDetachedAbortIsNotRun() {
        StreamControl control = new StreamControl(clock.ticker(), waiter);
        AtomicInteger aborts = new AtomicInteger();
        control.attach(aborts::incrementAndGet);
        control.detach();

        control.force();
        control.stop();

        assertThat(aborts).hasValue(0);
    }

    @Test
    void aPauseEndsWhenTheClockReachesItsMoment() throws Exception {
        StreamControl control = new StreamControl(clock.ticker(), waiter);
        Instant until = clock.instant().plusSeconds(3);
        Future<?> paused = pausing(control, Deadline.after(clock.ticker(), Duration.ofSeconds(3)), SLICE);
        parking.awaitUntilRecorded(until);
        awaitStillWaiting(paused);

        clock.advance(Duration.ofSeconds(3));

        paused.get(TestPatience.SECONDS, TimeUnit.SECONDS);
        assertThat(paused.state()).isEqualTo(Future.State.SUCCESS);
        assertThat(clock.instant()).as("it ended because the clock reached the moment").isEqualTo(until);
    }

    @Test
    void aPauseRecordsProgressEverySliceAndWaitsNoLongerThanTheSlice() throws Exception {
        StreamControl control = new StreamControl(clock.ticker(), waiter);
        Instant start = clock.instant();
        Future<?> paused = pausing(control, Deadline.after(clock.ticker(), Duration.ofSeconds(25)), SLICE);
        parking.awaitUntilRecorded(start.plusSeconds(10));
        awaitStillWaiting(paused);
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
        StreamControl control = new StreamControl(clock.ticker(), waiter);
        Instant until = clock.instant().plusSeconds(3);
        Future<?> paused = pausing(control, Deadline.after(clock.ticker(), Duration.ofSeconds(3)), SLICE);
        parking.awaitUntilRecorded(until);
        awaitStillWaiting(paused);

        control.force();

        paused.get(TestPatience.SECONDS, TimeUnit.SECONDS);
        assertThat(clock.instant()).isBefore(until);
    }

    @Test
    void aPauseEndsAtOnceOnAStop() throws Exception {
        StreamControl control = new StreamControl(clock.ticker(), waiter);
        Instant until = clock.instant().plusSeconds(3);
        Future<?> paused = pausing(control, Deadline.after(clock.ticker(), Duration.ofSeconds(3)), SLICE);
        parking.awaitUntilRecorded(until);
        awaitStillWaiting(paused);

        control.stop();

        paused.get(TestPatience.SECONDS, TimeUnit.SECONDS);
        assertThat(paused.state()).isEqualTo(Future.State.SUCCESS);
        assertThat(clock.instant()).as("it ended before its moment").isBefore(until);
    }

    @Test
    void aPauseDoesNotStartWhenAlreadyStoppedOrForced() throws Exception {
        StreamControl stopped = new StreamControl(clock.ticker(), waiter);
        stopped.stop();
        StreamControl forced = new StreamControl(clock.ticker(), waiter);
        forced.force();

        stopped.pause(Deadline.after(clock.ticker(), Duration.ofSeconds(3)), SLICE);
        forced.pause(Deadline.after(clock.ticker(), Duration.ofSeconds(3)), SLICE);

        assertThat(parking.entries()).isZero();
    }

    // ---- the stale-stream timer ----

    private static ScheduledHandle counting(AtomicInteger starts, AtomicInteger cancels) {
        starts.incrementAndGet();
        return cancels::incrementAndGet;
    }

    @Test
    void theStaleTimerIsArmedOnceAndALaterArmKeepsTheFirst() {
        StreamControl control = new StreamControl(clock.ticker(), waiter);
        AtomicInteger starts = new AtomicInteger();
        AtomicInteger cancels = new AtomicInteger();

        control.armStale(() -> counting(starts, cancels));
        control.armStale(() -> counting(starts, cancels));

        assertThat(starts).hasValue(1);
        assertThat(cancels).hasValue(0);
    }

    @Test
    void disarmingCancelsTheTimerOnceAndAllowsAnotherToBeArmed() {
        StreamControl control = new StreamControl(clock.ticker(), waiter);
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
        StreamControl control = new StreamControl(clock.ticker(), waiter);
        AtomicInteger starts = new AtomicInteger();
        AtomicInteger cancels = new AtomicInteger();
        control.armStale(() -> counting(starts, cancels));

        control.stop();
        control.armStale(() -> counting(starts, cancels));

        assertThat(cancels).hasValue(1);
        assertThat(starts).hasValue(1);
    }

    @Test
    void aTaskSetBeforeTheNextTakeRunsOnceAndAheadOfTheLook() {
        StreamControl control = new StreamControl(clock.ticker(), waiter);
        AtomicInteger runs = new AtomicInteger();
        control.beforeNextTake(() -> {
            runs.incrementAndGet();
            control.force();
        });

        assertThat(control.takeForced()).as("what the task forced is seen by this take").isTrue();
        assertThat(control.takeForced()).isFalse();
        assertThat(runs).hasValue(1);
    }
}
