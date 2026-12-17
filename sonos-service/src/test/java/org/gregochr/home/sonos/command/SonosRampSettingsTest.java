package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

/** The limits of ramps in this service. */
class SonosRampSettingsTest {

    @Test
    void theLimitsAreKeptAsGiven() {
        SonosRampSettings settings = new SonosRampSettings(3, 5L);

        assertThat(settings.maxActive()).isEqualTo(3);
        assertThat(settings.markLifeNanos()).isEqualTo(5L);
    }

    @Test
    void theDefaultsAreSixteenRoomsAndAMinute() {
        assertThat(SonosRampSettings.DEFAULT.maxActive()).isEqualTo(16);
        assertThat(SonosRampSettings.DEFAULT.markLifeNanos()).isEqualTo(60_000_000_000L);
    }

    @Test
    void theSmallestLimitsAreOne() {
        assertThat(new SonosRampSettings(1, 1L).maxActive()).isEqualTo(1);
    }

    @Test
    void noRoomsAtOnceIsRefused() {
        assertThatIllegalArgumentException().isThrownBy(() -> new SonosRampSettings(0, 1L));
    }

    @Test
    void aMarkThatLivesNoTimeIsRefused() {
        assertThatIllegalArgumentException().isThrownBy(() -> new SonosRampSettings(1, 0L));
    }

    @Test
    void noMemoryOfStopsIsRefused() {
        assertThatIllegalArgumentException().isThrownBy(() -> new SonosRampSettings(1, 1L, null));
    }
}
