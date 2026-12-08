package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.junit.jupiter.api.Test;

class ResyncThrottleTest {

    private static final Duration WINDOW = Duration.ofSeconds(5);

    private final ManualClock clock = new ManualClock();
    private final ManualScheduler scheduler = new ManualScheduler(clock);
    private final AtomicInteger runs = new AtomicInteger();
    private final ResyncThrottle throttle = new ResyncThrottle(clock, scheduler, Runnable::run, WINDOW,
        runs::incrementAndGet);

    @Test
    void theFirstRequestRunsAtOnce() {
        throttle.request();
        assertThat(runs.get()).isEqualTo(1);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void anyNumberOfRequestsInsideTheWindowBecomeOneTrailingRunAtTheEndOfIt() {
        throttle.request();
        for (int i = 0; i < 1000; i++) {
            clock.advance(Duration.ofMillis(1));
            throttle.request();
        }
        assertThat(runs.get()).isEqualTo(1);
        assertThat(scheduler.pendingTasks()).isEqualTo(1);
        scheduler.advance(WINDOW.minusSeconds(2));
        assertThat(runs.get()).isEqualTo(1);
        scheduler.advance(Duration.ofSeconds(2));
        assertThat(runs.get()).isEqualTo(2);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aStormThatKeepsComingGivesOneRunPerWindowNoMore() {
        for (int second = 0; second < 60; second++) {
            throttle.request();
            throttle.request();
            scheduler.advance(Duration.ofSeconds(1));
        }
        // 60 s of overflows, a window of 5 s: the immediate run, then one per window.
        assertThat(runs.get()).isLessThanOrEqualTo(13);
        assertThat(runs.get()).isGreaterThanOrEqualTo(11);
    }

    @Test
    void aRequestAfterAQuietWindowRunsAtOnceAgain() {
        throttle.request();
        scheduler.advance(WINDOW);
        throttle.request();
        assertThat(runs.get()).isEqualTo(2);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aRequestInsideTheWindowAfterTheTrailingRunWaitsForTheNextWindow() {
        throttle.request();
        throttle.request();
        scheduler.advance(WINDOW);
        assertThat(runs.get()).isEqualTo(2);
        throttle.request();
        assertThat(runs.get()).isEqualTo(2);
        scheduler.advance(WINDOW);
        assertThat(runs.get()).isEqualTo(3);
    }
}
