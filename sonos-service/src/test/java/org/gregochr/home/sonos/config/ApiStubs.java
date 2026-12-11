package org.gregochr.home.sonos.config;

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

}
