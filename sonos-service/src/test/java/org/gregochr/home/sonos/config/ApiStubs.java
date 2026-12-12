package org.gregochr.home.sonos.config;

import java.time.Duration;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.art.ArtLimits;
import org.gregochr.home.sonos.device.ArtSource;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/**
 * For the endpoint tests: the real service with an in-memory {@link FakeSonos} where the speakers would be, and a
 * link that looks nowhere. The queues, the executor, the locks and the assembler are the real ones.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import(TestNetwork.class)
public class ApiStubs {

    @Bean
    @Primary
    FakeSonos fakeSonos() {
        return new FakeSonos();
    }

    @Bean
    @Primary
    ArtSource fakeArtSource(FakeSonos sonos) {
        return sonos.art();
    }

    /** Art bounds whose waits are patience, so a held fetch never makes a follower give up in a test. */
    @Bean
    @Primary
    ArtLimits patientArtLimits() {
        return new ArtLimits(Duration.ofMillis(500), TestPatience.SOCKET, 4, 1, 16, 64, 16L * 1024 * 1024,
            Duration.ofMinutes(10), Duration.ofSeconds(60), Duration.ofSeconds(10));
    }
}
