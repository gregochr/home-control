package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The three words of {@code sonos.art.outside}. */
class OutsideModeTest {

    @Test
    void theThreeWordsAreReadInAnyCase() {
        assertThat(OutsideMode.parse("any")).isEqualTo(OutsideMode.ANY);
        assertThat(OutsideMode.parse("ANY")).isEqualTo(OutsideMode.ANY);
        assertThat(OutsideMode.parse(" Listed ")).isEqualTo(OutsideMode.LISTED);
        assertThat(OutsideMode.parse("off")).isEqualTo(OutsideMode.OFF);
    }

    @Test
    void nothingMeansAny() {
        assertThat(OutsideMode.parse(null)).isEqualTo(OutsideMode.ANY);
        assertThat(OutsideMode.parse("  ")).isEqualTo(OutsideMode.ANY);
    }

    @Test
    void anyOtherWordIsRefusedNamingTheProperty() {
        assertThatThrownBy(() -> OutsideMode.parse("none")).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("sonos.art.outside");
        assertThatThrownBy(() -> OutsideMode.parse("true")).isInstanceOf(IllegalArgumentException.class);
    }
}
