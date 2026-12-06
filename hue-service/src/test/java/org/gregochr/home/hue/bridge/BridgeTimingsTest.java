package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class BridgeTimingsTest {

    private static final Duration ONE = Duration.ofSeconds(1);

    @Test
    void theDefaultsAreThePlansValues() {
        BridgeTimings defaults = BridgeTimings.defaults();

        assertThat(defaults.connect()).isEqualTo(Duration.ofSeconds(2));
        assertThat(defaults.request()).isEqualTo(Duration.ofSeconds(5));
        assertThat(defaults.retryBudget()).isEqualTo(Duration.ofSeconds(5));
        assertThat(defaults.backoffInitial()).isEqualTo(Duration.ofMillis(250));
        assertThat(defaults.backoffMax()).isEqualTo(Duration.ofSeconds(2));
        assertThat(defaults.maxBodyBytes()).isEqualTo(4L * 1024 * 1024);
    }

    @Test
    void everyDurationMustBePositive() {
        assertThatIllegalArgumentException().isThrownBy(() -> new BridgeTimings(Duration.ZERO, ONE, ONE, ONE, ONE, 1))
            .withMessageContaining("connect");
        assertThatIllegalArgumentException().isThrownBy(() -> new BridgeTimings(ONE, Duration.ZERO, ONE, ONE, ONE, 1))
            .withMessageContaining("request");
        assertThatIllegalArgumentException().isThrownBy(() -> new BridgeTimings(ONE, ONE, Duration.ZERO, ONE, ONE, 1))
            .withMessageContaining("retryBudget");
        assertThatIllegalArgumentException().isThrownBy(() -> new BridgeTimings(ONE, ONE, ONE, Duration.ZERO, ONE, 1))
            .withMessageContaining("backoffInitial");
        assertThatIllegalArgumentException().isThrownBy(() -> new BridgeTimings(ONE, ONE, ONE, ONE, Duration.ZERO, 1))
            .withMessageContaining("backoffMax");
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new BridgeTimings(ONE, ONE, ONE, ONE, ONE.negated(), 1))
            .withMessageContaining("backoffMax");
    }

    @Test
    void theBodyCapMustBePositive() {
        assertThatIllegalArgumentException().isThrownBy(() -> new BridgeTimings(ONE, ONE, ONE, ONE, ONE, 0))
            .withMessageContaining("maxBodyBytes");
        assertThat(new BridgeTimings(ONE, ONE, ONE, ONE, ONE, 1).maxBodyBytes()).isEqualTo(1);
    }
}
