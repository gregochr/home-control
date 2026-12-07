package org.gregochr.home.sonos.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.sonos.testing.FakeSonos;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

/** Startup: what stops it, and what the documented defaults are. */
@Tag("spring")
class StartupTest {

    private static final String PORT = "--server.port=0";

    private static SpringApplicationBuilder builder(String... extra) {
        List<String> properties = new ArrayList<>();
        properties.addAll(List.of(extra));
        return new SpringApplicationBuilder(SonosServiceApplication.class, ApiStubs.class)
            .profiles("test").web(WebApplicationType.SERVLET).properties(properties.toArray(String[]::new));
    }

    private static Throwable rootCause(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private void failsWith(SpringApplicationBuilder builder, String... fragments) {
        assertThatThrownBy(() -> builder.run(PORT).close()).satisfies(failure -> {
            String messages = failure.getMessage() + " " + rootCause(failure).getMessage();
            for (String fragment : fragments) {
                assertThat(messages).contains(fragment);
            }
        });
    }

    @Test
    void aBadVolumeStepStopsStartup() {
        failsWith(builder("sonos.volume-step=0"), "sonos.volume-step");
    }

    @Test
    void aBadMaxVolumeStopsStartup() {
        failsWith(builder("sonos.max-volume=101"), "sonos.max-volume");
    }

    @Test
    void aBadHouseholdStopsStartup() {
        failsWith(builder("sonos.household=not-a-hash"), "sonos.household");
    }

    @Test
    void aSeedThatIsNotAnIpv4LiteralStopsStartup() {
        failsWith(builder("sonos.seed-ips[0]=speaker.local"), "IPv4");
    }

    @Test
    void aBadPerRoomCapStopsStartup() {
        failsWith(builder("sonos.max-volume-per-room.Bad Key=30"), "sonos.max-volume-per-room");
    }

    @Test
    void theDefaultsAreThoseOfTheDocumentedConfiguration() {
        try (ConfigurableApplicationContext context = builder().run(PORT)) {
            Environment environment = context.getEnvironment();
            assertThat(environment.getProperty("management.endpoints.web.exposure.include")).isEqualTo("health");
            assertThat(environment.getProperty("springdoc.api-docs.enabled")).isEqualTo("false");
            assertThat(environment.getProperty("spring.application.name")).isEqualTo("sonos-service");
            assertThat(context.getBean(FakeSonos.class)).isNotNull();
        }
    }

    @Test
    void outsideTheTestProfileAMissingConfigYamlStopsStartup() {
        SpringApplicationBuilder builder = new SpringApplicationBuilder(SonosServiceApplication.class)
            .profiles("production");
        assertThatThrownBy(() -> builder.run(PORT).close()).hasStackTraceContaining("/config/config.yaml");
    }
}
