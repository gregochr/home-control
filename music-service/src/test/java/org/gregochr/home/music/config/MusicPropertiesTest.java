package org.gregochr.home.music.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.Test;

/** The bounds of the read period. */
class MusicPropertiesTest {

    private static MusicProperties period(Duration period) {
        return new MusicProperties(8785, Path.of("x"), period);
    }

    @Test
    void theReadPeriodRunsFromOneSecondToSixty() {
        assertThat(period(Duration.ofSeconds(1)).readPeriod()).isEqualTo(Duration.ofSeconds(1));
        assertThat(period(Duration.ofSeconds(60)).readPeriod()).isEqualTo(Duration.ofSeconds(60));
        assertThatIllegalArgumentException().isThrownBy(() -> period(Duration.ofMillis(999)));
        assertThatIllegalArgumentException().isThrownBy(() -> period(Duration.ofSeconds(61)));
    }
}
