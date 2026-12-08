package org.gregochr.home.platform.web.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.liveness.Watchdog;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.Ticker;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The watchdog's schedule follows the application lifecycle and never runs twice. */
@Tag("spring")
class WatchdogLifecycleTest {

    private final ManualScheduler scheduler = new ManualScheduler();
    private final WatchdogLifecycle lifecycle = new WatchdogLifecycle(
        Watchdog.withTicker(new LivenessRegistry(), Ticker.forClock(scheduler.clock()), scheduler, status -> { }));

    @Test
    void startingSchedulesTheWatchdogOnceAndStoppingCancelsIt() {
        assertThat(lifecycle.isRunning()).isFalse();
        lifecycle.start();
        lifecycle.start();
        assertThat(lifecycle.isRunning()).isTrue();
        assertThat(scheduler.pendingTasks()).isEqualTo(1);
        lifecycle.stop();
        assertThat(lifecycle.isRunning()).isFalse();
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void stoppingWhenNotStartedIsHarmless() {
        lifecycle.stop();
        assertThat(lifecycle.isRunning()).isFalse();
    }

    @Test
    void itRunsInTheLastPhaseSoItStopsFirst() {
        assertThat(lifecycle.getPhase()).isEqualTo(Integer.MAX_VALUE);
    }
}
