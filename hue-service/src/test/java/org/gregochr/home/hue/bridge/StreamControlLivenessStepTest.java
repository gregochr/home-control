package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Condition;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The event-stream loop's progress, its pauses and its liveness check are measured on the monotonic ticker. Each test
 * steps the wall clock by an hour, forwards or backwards, with a ticker coupled to the clock (it moves with
 * {@code advance} and not with {@code jumpTo}): a forward step must not fail the liveness check, a backward one
 * must not hide a loop that has stopped, and the limit is exact to the nanosecond.
 */
class StreamControlLivenessStepTest {

    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration LIMIT = Duration.ofSeconds(60);

    private final ManualClock clock = new ManualClock();
    private final ManualTicker ticker = new ManualTicker();
    private final CountDownLatch release = new CountDownLatch(1);
    private MonitorRig m;

    /** A waiter that records each deadline, steps the wall clock on its first wait and runs the ticker to it. */
    private final class SteppingWaiter implements Waiter {

        private final Duration step;
        private final AtomicBoolean stepped = new AtomicBoolean();
        private final List<Deadline> waits = new ArrayList<>();

        SteppingWaiter(Duration step) {
            this.step = step;
        }

        @Override
        public boolean awaitUntil(Condition condition, Deadline deadline) {
            waits.add(deadline);
            if (stepped.compareAndSet(false, true)) {
                clock.jumpTo(clock.instant().plus(step));
            }
            long left = deadline.remainingNanos();
            if (left > 0) {
                clock.advance(Duration.ofNanos(left));
            }
            return false;
        }
    }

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

    @ParameterizedTest
    @MethodSource("steps")
    void idleCountsTheTickerAndNoStepOfTheWallClockChangesIt(Duration step) {
        clock.coupleTicker(ticker);
        StreamControl control = new StreamControl(clock.ticker(), new SteppingWaiter(step));
        assertThat(control.idle()).isZero();

        clock.jumpTo(clock.instant().plus(step));
        assertThat(control.idle()).as("a step of the wall clock is no idle time").isZero();

        clock.advance(LIMIT.minusNanos(1));
        assertThat(control.idle()).isEqualTo(LIMIT.minusNanos(1));
        clock.advance(Duration.ofNanos(1));
        assertThat(control.idle()).isEqualTo(LIMIT);

        control.touch();
        assertThat(control.idle()).isZero();
    }

    @ParameterizedTest
    @MethodSource("steps")
    void aPauseWaitsExactlyItsLengthOfTickerWhateverTheWallClockDidAndRecordsProgressEverySlice(Duration step)
            throws Exception {
        clock.coupleTicker(ticker);
        SteppingWaiter waiter = new SteppingWaiter(step);
        StreamControl control = new StreamControl(clock.ticker(), waiter);
        long start = ticker.getAsLong();

        control.pause(Deadline.after(clock.ticker(), Duration.ofSeconds(25)), Duration.ofSeconds(10));

        assertThat(ticker.getAsLong() - start).isEqualTo(Duration.ofSeconds(25).toNanos());
        assertThat(waiter.waits).extracting(deadline -> deadline.tick() - start).containsExactly(
            Duration.ofSeconds(10).toNanos(), Duration.ofSeconds(20).toNanos(), Duration.ofSeconds(25).toNanos());
        assertThat(control.idle()).as("progress was last recorded at the 20 s mark")
            .isEqualTo(Duration.ofSeconds(5));
    }

    @ParameterizedTest
    @MethodSource("steps")
    void aPauseWhoseDeadlineHasJustPassedDoesNotWait(Duration step) throws Exception {
        clock.coupleTicker(ticker);
        SteppingWaiter waiter = new SteppingWaiter(step);
        StreamControl control = new StreamControl(clock.ticker(), waiter);

        control.pause(Deadline.after(clock.ticker(), Duration.ZERO), Duration.ofSeconds(10));

        assertThat(waiter.waits).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("steps")
    void theLoopsLivenessCheckIsExactAtTheLimitWhateverTheWallClockDid(Duration step) throws Exception {
        m = MonitorRig.createSteppable(1_000);
        FakeStream stream = new FakeStream();
        m.rig.fake.enqueueAt(FakeStream.PATH, stream.reply());
        m.rig.fake.enqueueAt(MonitorRig.RESOURCE, FakeBridge.holdUntil(release,
            FakeBridge.json(200, MonitorRig.snapshot())));
        m.monitor.start();
        m.rig.fake.awaitRequestsTo(MonitorRig.RESOURCE, 1);
        assertThat(m.liveness.evaluate().healthy()).isTrue();

        m.rig.clock.jumpTo(m.rig.clock.instant().plus(step));
        assertThat(m.liveness.evaluate().healthy()).as("a step of the wall clock is no lack of progress").isTrue();
        m.rig.clock.advance(LIMIT);
        assertThat(m.liveness.evaluate().healthy()).as("exactly the limit is within it").isTrue();
        m.rig.clock.advance(Duration.ofNanos(1));
        Liveness check = m.liveness.evaluate().checks().get(EventStreamLoop.LIVENESS_NAME);

        assertThat(check.healthy()).isFalse();
        assertThat(check.reason()).contains("60 s");
    }
}
