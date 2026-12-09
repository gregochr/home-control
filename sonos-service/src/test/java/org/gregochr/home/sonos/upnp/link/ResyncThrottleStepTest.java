package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The resynchronisation window on the monotonic ticker: the wall clock is stepped by an hour either way while the
 * ticker, coupled to it, only moves forwards with {@code advance}. A step backwards must not defer a
 * resynchronisation (and with it every overflow's recovery) by the size of the step, and a step forwards must not let
 * one through early.
 *
 * <p>{@link #theTrailingRunStartsANewWindowOnTheTicker()} is a regression pin: it also passes on the wall-clock code.
 */
class ResyncThrottleStepTest {

    private static final Duration WINDOW = Duration.ofSeconds(5);
    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration NANO = Duration.ofNanos(1);

    private final ManualClock clock = new ManualClock();
    private final ManualScheduler scheduler = new ManualScheduler(clock);
    private final AtomicInteger runs = new AtomicInteger();
    private ResyncThrottle throttle;

    @BeforeEach
    void coupleTheTicker() {
        clock.coupleTicker(new ManualTicker());
        throttle = new ResyncThrottle(clock.ticker(), scheduler, Runnable::run, WINDOW, runs::incrementAndGet);
    }

    private void stepWallClock(Duration by) {
        clock.jumpTo(clock.instant().plus(by));
    }

    @Test
    void aStepBackwardsDoesNotDeferARequestPastTheEndOfTheWindow() {
        throttle.request();
        stepWallClock(HOUR.negated());
        clock.advance(WINDOW.minus(NANO));
        throttle.request();
        assertThat(runs.get()).as("1 ns before the window ends").isEqualTo(1);
        scheduler.advance(NANO);
        assertThat(runs.get()).as("the trailing run, at the end of the window").isEqualTo(2);
    }

    @Test
    void aRequestExactlyAtTheEndOfTheWindowRunsAtOnceWhateverTheWallClockSays() {
        throttle.request();
        stepWallClock(HOUR.negated());
        clock.advance(WINDOW);
        throttle.request();
        assertThat(runs.get()).isEqualTo(2);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aStepForwardsDoesNotLetARequestThroughEarly() {
        throttle.request();
        stepWallClock(HOUR);
        throttle.request();
        assertThat(runs.get()).isEqualTo(1);
        assertThat(scheduler.pendingTasks()).as("one trailing run, for the end of the window").isEqualTo(1);
        scheduler.advance(WINDOW.minus(NANO));
        assertThat(runs.get()).as("1 ns before the window ends").isEqualTo(1);
        scheduler.advance(NANO);
        assertThat(runs.get()).as("exactly at").isEqualTo(2);
    }

    @Test
    void theTrailingRunStartsANewWindowOnTheTicker() {
        throttle.request();
        throttle.request();
        stepWallClock(HOUR.negated());
        scheduler.advance(WINDOW);
        assertThat(runs.get()).isEqualTo(2);
        clock.advance(WINDOW.minus(NANO));
        throttle.request();
        assertThat(runs.get()).as("1 ns before the new window ends").isEqualTo(2);
        clock.advance(NANO);
        throttle.request();
        assertThat(runs.get()).as("exactly at").isEqualTo(3);
    }
}
