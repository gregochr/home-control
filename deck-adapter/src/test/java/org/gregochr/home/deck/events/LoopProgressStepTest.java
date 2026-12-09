package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Liveness is measured on the monotonic ticker: a forward step of the wall clock must not fail a healthy loop (and so
 * halt the process), and a backward step must not hide a stuck one.
 */
class LoopProgressStepTest {

    private static final Duration LIMIT = Duration.ofSeconds(120);
    private static final Duration NANO = Duration.ofNanos(1);

    private final ManualClock clock = new ManualClock();
    private final ManualTicker ticker = new ManualTicker();
    private final LoopProgress progress;

    LoopProgressStepTest() {
        clock.coupleTicker(ticker);
        progress = new LoopProgress(new StreamEnvironment(clock, ticker, new ManualScheduler(clock),
            new ParkingWaiter(clock), new FixedRandom(0.5), new LivenessRegistry()), LIMIT, "hue");
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aStepDoesNotMoveTheEdgeOfTheLimit(long stepSeconds) {
        clock.advance(LIMIT.minus(NANO));
        clock.jumpTo(clock.instant().plusSeconds(stepSeconds));
        assertThat(progress.check(true).healthy()).as("1 ns before the limit").isTrue();

        clock.advance(NANO);
        assertThat(progress.check(true).healthy()).as("exactly at the limit").isTrue();

        clock.advance(NANO);
        assertThat(progress.check(true).healthy()).as("1 ns past it").isFalse();
        assertThat(progress.check(true).reason()).contains("hue", "no progress for 120 s");
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aStepAfterProgressDoesNotFailAHealthyLoopOrHideAStuckOne(long stepSeconds) {
        clock.advance(Duration.ofSeconds(100));
        progress.touch();
        clock.jumpTo(clock.instant().plusSeconds(stepSeconds));

        assertThat(progress.check(true).healthy()).as("just touched, however the wall clock moved").isTrue();
        clock.advance(LIMIT);
        assertThat(progress.check(true).healthy()).as("exactly the limit since the touch").isTrue();
        clock.jumpTo(clock.instant().minusSeconds(stepSeconds));
        clock.advance(NANO);
        assertThat(progress.check(true).healthy()).as("stepped back again, still stuck").isFalse();
    }

    /** Regression pin: a loop that is not running is never failing, on the wall-clock code too. */
    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aLoopThatIsNotRunningIsNeverFailingWhateverTheClockDoesRegressionPin(long stepSeconds) {
        clock.advance(LIMIT.multipliedBy(2));
        clock.jumpTo(clock.instant().plusSeconds(stepSeconds));

        assertThat(progress.check(false).healthy()).isTrue();
    }
}
