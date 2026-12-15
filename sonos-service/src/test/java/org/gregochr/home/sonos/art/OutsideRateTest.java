package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.junit.jupiter.api.Test;

/** At most 60 outside fetches a minute, counted on a ticker the test moves. */
class OutsideRateTest {

    private final ManualTicker ticker = new ManualTicker();

    @Test
    void sixtyFetchesAreAllowedAtOnceAndTheSixtyFirstIsNot() {
        OutsideRate rate = new OutsideRate(ticker, 60);

        for (int at = 0; at < 60; at++) {
            assertThat(rate.tryAcquire()).as("fetch %d", at).isTrue();
        }
        assertThat(rate.tryAcquire()).isFalse();
    }

    @Test
    void oneMoreFetchIsAllowedEverySecondOnceTheBurstIsSpent() {
        OutsideRate rate = new OutsideRate(ticker, 60);
        for (int at = 0; at < 60; at++) {
            rate.tryAcquire();
        }

        ticker.advance(Duration.ofMillis(999));
        assertThat(rate.tryAcquire()).isFalse();
        ticker.advance(Duration.ofMillis(1));
        assertThat(rate.tryAcquire()).isTrue();
        assertThat(rate.tryAcquire()).isFalse();
    }

    @Test
    void aLongQuietSpellRefillsOnlyUpToTheBurst() {
        OutsideRate rate = new OutsideRate(ticker, 60);
        for (int at = 0; at < 60; at++) {
            rate.tryAcquire();
        }

        ticker.advance(Duration.ofHours(1));
        for (int at = 0; at < 60; at++) {
            assertThat(rate.tryAcquire()).isTrue();
        }
        assertThat(rate.tryAcquire()).isFalse();
    }

    @Test
    void aSmallerRateSpacesFetchesFurtherApart() {
        OutsideRate rate = new OutsideRate(ticker, 2);

        assertThat(rate.tryAcquire()).isTrue();
        assertThat(rate.tryAcquire()).isTrue();
        assertThat(rate.tryAcquire()).isFalse();
        ticker.advance(Duration.ofSeconds(29));
        assertThat(rate.tryAcquire()).isFalse();
        ticker.advance(Duration.ofSeconds(1));
        assertThat(rate.tryAcquire()).isTrue();
    }

    @Test
    void theLimiterRefusesWhatCannotWork() {
        assertThatThrownBy(() -> new OutsideRate(ticker, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OutsideRate(null, 60)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void oneAMinuteIsTheSmallestRateAndAllowsOneFetch() {
        OutsideRate rate = new OutsideRate(ticker, 1);

        assertThat(rate.tryAcquire()).isTrue();
        assertThat(rate.tryAcquire()).isFalse();
    }
}
