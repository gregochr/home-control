package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;

/** The setting that lets {@link FakeStream} treat any end of its stream as the client's. */
class FakeStreamTest {

    @Test
    void noResponseTimerOfTheJdkTestServerCanCloseAStreamWithinTheTestPatience() {
        long limitSeconds = Long.getLong("sun.net.httpserver.maxRspTime", Long.MAX_VALUE);

        assertThat(limitSeconds).as("see test.httpserver.maxRspTime in this module's pom")
            .isGreaterThan(TestPatience.NETWORK_SECONDS * 10);
    }
}
