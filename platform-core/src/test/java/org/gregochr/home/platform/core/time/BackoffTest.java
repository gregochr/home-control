package org.gregochr.home.platform.core.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.gregochr.home.platform.core.testing.FixedRandom;
import org.junit.jupiter.api.Test;

class BackoffTest {

    private static final Duration INITIAL = Duration.ofMillis(250);
    private static final Duration MAX = Duration.ofSeconds(2);

    private static Backoff backoff(double random) {
        return new Backoff(INITIAL, MAX, new FixedRandom(random));
    }

    @Test
    void theDelaysDoubleFrom250MillisecondsToTwoSecondsAndStayThere() {
        Backoff backoff = backoff(0.5);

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
        Backoff backoff = new Backoff(Duration.ofSeconds(10), MAX, new FixedRandom(0.5));

        assertThat(backoff.delay(0)).isEqualTo(MAX);
    }

    @Test
    void aZeroOrNegativeInitialOrMaximumIsRejected() {
        FixedRandom random = new FixedRandom(0.5);

        assertThatThrownBy(() -> new Backoff(Duration.ZERO, MAX, random))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("The initial delay must be positive: PT0S");
        assertThatThrownBy(() -> new Backoff(Duration.ofMillis(-1), MAX, random))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("initial");
        assertThatThrownBy(() -> new Backoff(INITIAL, Duration.ZERO, random))
            .isInstanceOf(IllegalArgumentException.class).hasMessage("The max delay must be positive: PT0S");
        assertThatThrownBy(() -> new Backoff(INITIAL, Duration.ofSeconds(-2), random))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("max");
    }

    @Test
    void aNullArgumentIsRejectedByName() {
        FixedRandom random = new FixedRandom(0.5);

        assertThatThrownBy(() -> new Backoff(null, MAX, random)).isInstanceOf(NullPointerException.class)
            .hasMessage("initial");
        assertThatThrownBy(() -> new Backoff(INITIAL, null, random)).isInstanceOf(NullPointerException.class)
            .hasMessage("max");
        assertThatThrownBy(() -> new Backoff(INITIAL, MAX, null)).isInstanceOf(NullPointerException.class)
            .hasMessage("random");
    }

    @Test
    void theSmallestPositiveDelaysAreAccepted() {
        Backoff backoff = new Backoff(Duration.ofNanos(1), Duration.ofNanos(1), new FixedRandom(0.5));

        assertThat(backoff.delay(0)).isEqualTo(Duration.ofNanos(1));
    }

    @Test
    void aHugeInitialDelayNeverOverflows() {
        Backoff backoff = new Backoff(Duration.ofDays(60_000), Duration.ofDays(106_000),
            new FixedRandom(0.5));

        assertThat(backoff.delay(1)).isEqualTo(Duration.ofDays(106_000));
        assertThat(backoff.delay(5)).isEqualTo(Duration.ofDays(106_000));
    }
}
