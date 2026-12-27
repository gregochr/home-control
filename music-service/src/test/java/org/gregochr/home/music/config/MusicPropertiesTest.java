package org.gregochr.home.music.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.Test;

/** The bounds of the read period, and the country. */
class MusicPropertiesTest {

    private static MusicProperties period(Duration period) {
        return new MusicProperties(8785, Path.of("x"), period, null);
    }

    @Test
    void theReadPeriodRunsFromOneSecondToSixty() {
        assertThat(period(Duration.ofSeconds(1)).readPeriod()).isEqualTo(Duration.ofSeconds(1));
        assertThat(period(Duration.ofSeconds(60)).readPeriod()).isEqualTo(Duration.ofSeconds(60));
        assertThatIllegalArgumentException().isThrownBy(() -> period(Duration.ofMillis(999)));
        assertThatIllegalArgumentException().isThrownBy(() -> period(Duration.ofSeconds(61)));
    }

    private static String country(String country) {
        return new MusicProperties(8785, Path.of("x"), Duration.ofSeconds(3), country).country();
    }

    @Test
    void theCountryIsOptionalAndTwoLetters() {
        assertThat(country(null)).isNull();
        assertThat(country("")).isNull();
        assertThat(country("  ")).isNull();
        assertThat(country("GB")).isEqualTo("gb");
        for (String wrong : new String[] {"g", "gbr", "g1", "g&", "gb "}) {
            assertThatIllegalArgumentException().isThrownBy(() -> country(wrong)).withMessageContaining(
                "music.country");
        }
    }
}
