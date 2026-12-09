package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The link's liveness window on the monotonic ticker. A step of the wall clock forwards must not fail the check (the
 * watchdog would halt the process for a scheduler that is ticking), and a step backwards must not hide a scheduler that
 * has stopped. The wall clock is stepped by an hour while the ticker, coupled to it, only moves with {@code advance}.
 *
 * <p>{@link #aTickAfterAStepStartsANewWindowOnTheTicker()} is a regression pin: it also passes on the wall-clock code.
 */
class LinkLivenessStepTest {

    private static final Duration WINDOW = Duration.ofMinutes(3);
    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration NANO = Duration.ofNanos(1);

    private final ManualClock clock = new ManualClock();
    private LinkLiveness liveness;

    @BeforeEach
    void coupleTheTicker() {
        clock.coupleTicker(new ManualTicker());
        liveness = new LinkLiveness(clock.ticker(), WINDOW);
    }

    private void stepWallClock(Duration by) {
        clock.jumpTo(clock.instant().plus(by));
    }

    @Test
    void aStepForwardsDoesNotFailTheCheck() {
        stepWallClock(HOUR);
        assertThat(liveness.check()).isEqualTo(Liveness.OK);
        liveness.tick();
        stepWallClock(HOUR);
        assertThat(liveness.check()).isEqualTo(Liveness.OK);
    }

    @Test
    void aStepBackwardsDoesNotHideAScheduleThatHasStopped() {
        liveness.tick();
        stepWallClock(HOUR.negated());
        clock.advance(WINDOW);
        assertThat(liveness.check()).as("exactly at the window").isEqualTo(Liveness.OK);
        clock.advance(NANO);
        assertThat(liveness.check().healthy()).as("1 ns past it").isFalse();
    }

    @Test
    void theWindowIsExclusiveOnTheTickerWhateverTheWallClockDid() {
        stepWallClock(HOUR);
        clock.advance(WINDOW.minus(NANO));
        assertThat(liveness.check()).as("1 ns before").isEqualTo(Liveness.OK);
        clock.advance(NANO);
        assertThat(liveness.check()).as("exactly at").isEqualTo(Liveness.OK);
        clock.advance(NANO);
        assertThat(liveness.check().healthy()).as("1 ns past").isFalse();
    }

    @Test
    void aTickAfterAStepStartsANewWindowOnTheTicker() {
        clock.advance(WINDOW.plusSeconds(1));
        assertThat(liveness.check().healthy()).isFalse();
        stepWallClock(HOUR.negated());
        liveness.tick();
        assertThat(liveness.check()).isEqualTo(Liveness.OK);
        clock.advance(WINDOW);
        assertThat(liveness.check()).isEqualTo(Liveness.OK);
        clock.advance(NANO);
        assertThat(liveness.check().healthy()).isFalse();
    }
}
