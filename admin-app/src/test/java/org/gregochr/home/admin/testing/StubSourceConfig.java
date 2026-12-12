package org.gregochr.home.admin.testing;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Puts a {@link StubSource} in place of the app's own source for a Spring test. */
@TestConfiguration(proxyBeanMethods = false)
public class StubSourceConfig {

    /**
     * Gives the stub source.
     *
     * @return the stub, which wins over the app's
     */
    @Bean
    @Primary
    public StubSource stubSource() {
        return new StubSource();
    }
}
