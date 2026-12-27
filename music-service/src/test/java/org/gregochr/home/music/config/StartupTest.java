package org.gregochr.home.music.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;

import org.gregochr.home.platform.core.testing.LoopbackBinding;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

/** Startup: what stops it and what does not. */
@Tag("spring")
class StartupTest {

    @TempDir
    Path directory;

    @Test
    void aMissingListDoesNotStopTheService() {
        try (ConfigurableApplicationContext context = AppRunner.builder(directory.resolve("nothing")).run()) {
            // The test resources bind loopback, as every module's do; in production it listens on every interface.
            LoopbackBinding.assertServerIsBoundToLoopback(
                context.getEnvironment().getRequiredProperty("local.server.port", Integer.class));
        }
    }

    @Test
    void aBadReadPeriodStopsStartup() {
        SpringApplicationBuilder builder = AppRunner.builder(directory.resolve("x"), "music.read-period=100ms");

        assertThatThrownBy(() -> builder.run().close()).hasStackTraceContaining("music.read-period");
    }

    @Test
    void theDefaultsAreThoseOfTheDocumentedConfiguration() {
        try (ConfigurableApplicationContext context = AppRunner.builder(directory.resolve("x")).run()) {
            Environment environment = context.getEnvironment();
            assertThat(environment.getProperty("management.endpoints.web.exposure.include")).isEqualTo("health");
            assertThat(environment.getProperty("springdoc.api-docs.enabled")).isEqualTo("false");
            assertThat(environment.getProperty("spring.application.name")).isEqualTo("music-service");
            assertThat(context.getBean(MusicProperties.class).readPeriod()).hasSeconds(3);
        }
    }

    @Test
    void outsideTheTestProfileAMissingConfigYamlStopsStartup() {
        SpringApplicationBuilder builder = new SpringApplicationBuilder(MusicServiceApplication.class)
            .profiles("production").properties("music.server-port=0");

        assertThatThrownBy(() -> builder.run().close()).hasStackTraceContaining("/config/config.yaml");
    }
}
