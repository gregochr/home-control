package org.gregochr.home.platform.web.env;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** The platform's defaults are the last resort: a service's own configuration always wins. */
@Tag("spring")
class HomeDefaultsPostProcessorTest {

    private final HomeDefaultsPostProcessor processor = new HomeDefaultsPostProcessor();

    @Test
    void theDefaultsAreAddedWithTheLowestPrecedence() {
        MockEnvironment environment = new MockEnvironment();
        processor.postProcessEnvironment(environment, null);
        assertThat(environment.getPropertySources().precedenceOf(
            environment.getPropertySources().get(HomeDefaultsPostProcessor.SOURCE_NAME)))
            .isEqualTo(environment.getPropertySources().size() - 1);
        assertThat(environment.getProperty("spring.threads.virtual.enabled")).isEqualTo("true");
        assertThat(environment.getProperty("spring.lifecycle.timeout-per-shutdown-phase")).isEqualTo("5s");
        assertThat(environment.getProperty("spring.web.resources.add-mappings")).isEqualTo("false");
        assertThat(environment.getProperty("server.tomcat.connection-timeout")).isEqualTo("10s");
        assertThat(environment.getProperty("logging.structured.format.console")).isEqualTo("ecs");
        assertThat(environment.getProperty("management.endpoint.health.probes.enabled")).isEqualTo("true");
        assertThat(environment.getProperty("spring.servlet.multipart.enabled")).isEqualTo("false");
        assertThat(environment.getProperty("server.tomcat.max-http-form-post-size")).isEqualTo("16KB");
    }

    @Test
    void anExplicitPropertyWins() {
        MockEnvironment environment = new MockEnvironment().withProperty("spring.lifecycle.timeout-per-shutdown-phase",
            "30s");
        processor.postProcessEnvironment(environment, null);
        assertThat(environment.getProperty("spring.lifecycle.timeout-per-shutdown-phase")).isEqualTo("30s");
        assertThat(environment.getProperty("server.tomcat.connection-timeout")).isEqualTo("10s");
    }
}
