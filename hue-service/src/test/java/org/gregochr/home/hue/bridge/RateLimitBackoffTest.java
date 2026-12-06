package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class RateLimitBackoffTest {

    private static final Duration INITIAL = Duration.ofMillis(250);
    private static final Duration MAX = Duration.ofSeconds(2);

    private static RateLimitBackoff backoff(double random) {
        return new RateLimitBackoff(INITIAL, MAX, new FixedRandom(random));
    }

    @Test
    void theDelaysDoubleFrom250MillisecondsToTwoSecondsAndStayThere() {
        RateLimitBackoff backoff = backoff(0.5);

        assertThat(backoff.delay(0)).isEqualTo(Duration.ofMillis(250));
        assertThat(backoff.delay(1)).isEqualTo(Duration.ofMillis(500));
        assertThat(backoff.delay(2)).isEqualTo(Duration.ofSeconds(1));
        assertThat(backoff.delay(3)).isEqualTo(Duration.ofSeconds(2));
        assertThat(backoff.delay(4)).isEqualTo(Duration.ofSeconds(2));
        assertThat(backoff.delay(500)).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void jitterSpreadsEachDelayByTwentyPercentEitherWay() {
        assertThat(backoff(0.0).delay(0)).isEqualTo(Duration.ofMillis(200));
        assertThat(backoff(1.0).delay(0)).isEqualTo(Duration.ofMillis(300));
        assertThat(backoff(0.0).delay(3)).isEqualTo(Duration.ofMillis(1_600));
        assertThat(backoff(1.0).delay(3)).isEqualTo(Duration.ofMillis(2_400));
        assertThat(backoff(0.25).delay(0)).isEqualTo(Duration.ofMillis(225));
    }

    @Test
    void anInitialDelayLongerThanTheMaximumIsCappedAtTheMaximum() {
        RateLimitBackoff backoff = new RateLimitBackoff(Duration.ofSeconds(10), MAX, new FixedRandom(0.5));

        assertThat(backoff.delay(0)).isEqualTo(MAX);
    }

    @Test
    void aHugeInitialDelayNeverOverflows() {
        RateLimitBackoff backoff = new RateLimitBackoff(Duration.ofDays(60_000), Duration.ofDays(106_000),
            new FixedRandom(0.5));

        assertThat(backoff.delay(1)).isEqualTo(Duration.ofDays(106_000));
        assertThat(backoff.delay(5)).isEqualTo(Duration.ofDays(106_000));
    }
}
