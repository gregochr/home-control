package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Freshness is measured on the monotonic ticker: a wall-clock step of an hour either way, at any point, moves neither
 * the end of the fresh window nor the age that is reported.
 */
class FreshnessStepTest {

    private static final Duration WINDOW = Duration.ofSeconds(30);
    private static final Duration NANO = Duration.ofNanos(1);

    private final ManualClock clock = new ManualClock();
    private final ManualTicker ticker = new ManualTicker();
    private final Freshness freshness;

    FreshnessStepTest() {
        clock.coupleTicker(ticker);
        freshness = new Freshness(WINDOW, ticker);
    }

    private void step(long seconds) {
        clock.jumpTo(clock.instant().plusSeconds(seconds));
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aStepBeforeTheWindowEndsDoesNotMoveItsEnd(long stepSeconds) {
        freshness.opened();
        freshness.caughtUp();
        clock.advance(Duration.ofSeconds(10));
        Instant before = clock.instant();

        step(stepSeconds);

        assertThat(clock.instant()).as("the wall clock really did step").isNotEqualTo(before);
        clock.advance(WINDOW.minusSeconds(10).minus(NANO));
        assertThat(freshness.link()).as("1 ns before the end of the window").isEqualTo(LinkState.OK);
        clock.advance(NANO);
        assertThat(freshness.link()).as("exactly at the end of the window").isEqualTo(LinkState.OK);
        clock.advance(NANO);
        assertThat(freshness.link()).as("1 ns past it").isEqualTo(LinkState.STALE);
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aStepAfterTheWholeWindowHasRunDoesNotMakeAStaleStreamFreshAgain(long stepSeconds) {
        freshness.opened();
        freshness.caughtUp();
        clock.advance(WINDOW.plus(NANO));
        assertThat(freshness.link()).isEqualTo(LinkState.STALE);

        step(stepSeconds);

        assertThat(freshness.link()).isEqualTo(LinkState.STALE);
        assertThat(freshness.isFresh()).isFalse();
        assertThat(freshness.activityAge()).isEqualTo(WINDOW.plus(NANO));
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aFreshStreamStaysFreshThroughAStepAndTheAgeIsTheTimeThatPassed(long stepSeconds) {
        freshness.opened();
        freshness.caughtUp();
        clock.advance(WINDOW);

        step(stepSeconds);

        assertThat(freshness.link()).as("exactly at the window, after the step").isEqualTo(LinkState.OK);
        assertThat(freshness.activityAge()).isEqualTo(WINDOW);
        assertThat(freshness.read()).isEqualTo(new Freshness.Reading(LinkState.OK, WINDOW));
    }

    /**
     * Regression pin: it passes on the wall-clock code too, because there the activity and the judgement both read
     * the stepped clock. It keeps the ticker version honest about the same thing: a step before the activity is
     * invisible to the window that follows.
     */
    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void activityAfterAStepRenewsTheWindowFromThenOnRegressionPin(long stepSeconds) {
        freshness.opened();
        freshness.caughtUp();
        clock.advance(Duration.ofSeconds(20));
        step(stepSeconds);

        freshness.activity();
        clock.advance(WINDOW.minus(NANO));

        assertThat(freshness.link()).isEqualTo(LinkState.OK);
        clock.advance(NANO);
        assertThat(freshness.link()).as("exactly 30 s after the activity").isEqualTo(LinkState.OK);
        clock.advance(NANO);
        assertThat(freshness.link()).isEqualTo(LinkState.STALE);
    }
}
