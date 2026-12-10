package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class TestPatienceTest {

    @Test
    void networkIsThePatienceAboveEightSecondsAndEightSecondsBelow() {
        assertThat(TestPatience.network(Duration.ofSeconds(20))).isEqualTo(Duration.ofSeconds(20));
        assertThat(TestPatience.network(Duration.ofSeconds(9))).isEqualTo(Duration.ofSeconds(9));
        assertThat(TestPatience.network(Duration.ofSeconds(8))).isEqualTo(Duration.ofSeconds(8));
        assertThat(TestPatience.network(Duration.ofSeconds(3))).isEqualTo(Duration.ofSeconds(8));
        assertThat(TestPatience.network(Duration.ofSeconds(1))).isEqualTo(Duration.ofSeconds(8));
    }

    @Test
    void readsAreATenthOfThePatienceButNeverUnderTwoSeconds() {
        assertThat(TestPatience.reads(Duration.ofSeconds(100))).isEqualTo(Duration.ofSeconds(10));
        assertThat(TestPatience.reads(Duration.ofSeconds(21))).isEqualTo(Duration.ofMillis(2_100));
        assertThat(TestPatience.reads(Duration.ofSeconds(20))).isEqualTo(Duration.ofSeconds(2));
        assertThat(TestPatience.reads(Duration.ofSeconds(3))).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void theLiveValuesFollowTheFormulasAndSocketIsFixed() {
        assertThat(TestPatience.NETWORK).isEqualTo(TestPatience.network(TestPatience.PATIENCE));
        assertThat(TestPatience.NETWORK_SECONDS).isEqualTo(TestPatience.NETWORK.toSeconds());
        assertThat(TestPatience.READS).isEqualTo(TestPatience.reads(TestPatience.PATIENCE));
        assertThat(TestPatience.SECONDS).isEqualTo(TestPatience.PATIENCE.toSeconds());
        assertThat(TestPatience.SOCKET).isEqualTo(Duration.ofSeconds(20));
        assertThat(TestPatience.SOCKET_SECONDS).isEqualTo(20L);
    }
}
