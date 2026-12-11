package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;

/** The bounds of the art service: the production values, and that no bound can be missing or not positive. */
class ArtLimitsTest {

    private static final Duration SECOND = Duration.ofSeconds(1);

    private static ArtLimits counts(int slots, int slotsPerPlayer, int waiters, int entries, long bytes) {
        return new ArtLimits(SECOND, SECOND, slots, slotsPerPlayer, waiters, entries, bytes, SECOND, SECOND, SECOND);
    }

    private static ArtLimits durations(Duration slotWait, Duration fetchTimeout, Duration imageTtl,
                                       Duration noArtTtl, Duration timeoutTtl) {
        return new ArtLimits(slotWait, fetchTimeout, 1, 1, 1, 1, 1, imageTtl, noArtTtl, timeoutTtl);
    }

    @Test
    void theProductionLimitsAreThoseOfThePlan() {
        ArtLimits limits = ArtLimits.production();

        assertThat(limits.slotWait()).isEqualTo(Duration.ofMillis(500));
        assertThat(limits.fetchTimeout()).isEqualTo(Duration.ofSeconds(3));
        assertThat(limits.slots()).isEqualTo(4);
        assertThat(limits.slotsPerPlayer()).isEqualTo(1);
        assertThat(limits.waiters()).isEqualTo(16);
        assertThat(limits.entries()).isEqualTo(64);
        assertThat(limits.bytes()).isEqualTo(16L * 1024 * 1024);
        assertThat(limits.imageTtl()).isEqualTo(Duration.ofMinutes(10));
        assertThat(limits.noArtTtl()).isEqualTo(Duration.ofSeconds(60));
        assertThat(limits.timeoutTtl()).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void eachCountAndSizeMustBePositive() {
        assertThatThrownBy(() -> counts(0, 1, 1, 1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> counts(1, 0, 1, 1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> counts(1, 1, 0, 1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> counts(1, 1, 1, 0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> counts(1, 1, 1, 1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThat(counts(1, 1, 1, 1, 1).slots()).isEqualTo(1);
    }

    @Test
    void eachDurationMustBePresent() {
        assertThatThrownBy(() -> durations(null, SECOND, SECOND, SECOND, SECOND))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> durations(SECOND, null, SECOND, SECOND, SECOND))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> durations(SECOND, SECOND, null, SECOND, SECOND))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> durations(SECOND, SECOND, SECOND, null, SECOND))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> durations(SECOND, SECOND, SECOND, SECOND, null))
            .isInstanceOf(NullPointerException.class);
    }
}
