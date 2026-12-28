package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.junit.jupiter.api.Test;

/** A loop is failing only when it runs and has made no progress for longer than the limit. */
class LoopProgressTest {

    private final ManualClock clock = new ManualClock();
    private final LoopProgress progress = new LoopProgress(new StreamEnvironment(
        clock.ticker(), new ManualScheduler(clock), new ParkingWaiter(clock), new FixedRandom(0.5),
        new LivenessRegistry()), Duration.ofSeconds(120), "hue");

    @Test
    void exactlyTheLimitIsStillHealthyAndAnyMoreIsNot() {
        clock.advance(Duration.ofSeconds(120));
        assertThat(progress.check(true).healthy()).isTrue();

        clock.advance(Duration.ofMillis(1));
        assertThat(progress.check(true).healthy()).isFalse();
        assertThat(progress.check(true).reason()).contains("hue", "no progress for 120 s");
    }

    @Test
    void progressStartsTheCountAgain() {
        clock.advance(Duration.ofSeconds(100));
        progress.touch();
        clock.advance(Duration.ofSeconds(100));

        assertThat(progress.check(true).healthy()).isTrue();
    }

    @Test
    void aLoopThatIsNotRunningIsNeverFailing() {
        clock.advance(Duration.ofHours(1));

        assertThat(progress.check(false).healthy()).isTrue();
    }
}
