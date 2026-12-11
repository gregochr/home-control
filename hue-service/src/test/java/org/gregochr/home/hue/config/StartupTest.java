package org.gregochr.home.hue.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;

import org.gregochr.home.hue.bridge.AppKey;
import org.gregochr.home.hue.bridge.BridgeEndpoint;
import org.gregochr.home.hue.bridge.LogCapture;
import org.gregochr.home.platform.core.testing.LoopbackBinding;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

/** Startup: what stops it, what never reaches a log, and what the key can and cannot come from. */
@Tag("spring")
class StartupTest {

    @TempDir
    Path directory;

    private static Throwable rootCause(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private void failsWith(SpringApplicationBuilder builder, String... fragments) {
        assertThatThrownBy(() -> builder.run().close()).satisfies(failure -> {
            String messages = failure.getMessage() + " " + rootCause(failure).getMessage();
            for (String fragment : fragments) {
                assertThat(messages).contains(fragment);
            }
        });
    }

    @Test
    void aMissingAppKeyFileStopsStartupAndPointsToSetup() {
        failsWith(AppRunner.builder(directory.resolve("missing")), "does not exist", "docs/SETUP.md");
    }

    @Test
    void anEmptyAppKeyFileStopsStartup() throws Exception {
        Path empty = java.nio.file.Files.writeString(directory.resolve("empty"), "\n");
        failsWith(AppRunner.builder(empty), "is empty");
    }

    @Test
    void aBridgeHostNameStopsStartup() {
        failsWith(AppRunner.builder(StubBeans.keyFile(), "hue.bridge-ip=bridge.local"), "hue.bridge-ip");
    }

    @Test
    void aBadBridgeIdStopsStartup() {
        failsWith(AppRunner.builder(StubBeans.keyFile(), "hue.bridge-id=xyz"), "hue.bridge-id");
    }

    @Test
    void aBadPinOfTheBridgeCertificateStopsStartup() {
        failsWith(AppRunner.builder(StubBeans.keyFile(), "hue.tls.pin-sha256=abc"), "pin");
    }

    @Test
    void anInvalidPinnedKeyStopsStartupAndNamesThePin() {
        failsWith(AppRunner.builder(StubBeans.keyFile(), "hue.pins.rooms.Bad Key=0123456789abcdef"),
            "hue.pins.rooms", "not valid");
    }

    @Test
    void anInvalidPinnedIdStopsStartupAndNamesThePin() {
        failsWith(AppRunner.builder(StubBeans.keyFile(), "hue.pins.zones.upstairs=not-an-id"),
            "hue.pins.zones.upstairs", "16 hex");
    }

    @Test
    void aDuplicatePinnedIdStopsStartup() {
        failsWith(AppRunner.builder(StubBeans.keyFile(), "hue.pins.scenes.one=0123456789abcdef",
            "hue.pins.scenes.two=0123456789abcdef"), "repeats an id");
    }

    @Test
    void theServerListensOnLoopbackOnly() {
        try (ConfigurableApplicationContext context = AppRunner.builder(StubBeans.keyFile()).run()) {
            LoopbackBinding.assertServerIsBoundToLoopback(
                context.getEnvironment().getRequiredProperty("local.server.port", Integer.class));
        }
    }

    @Test
    void theKeyIsReadFromTheFileAndItsToStringIsRedacted() {
        try (ConfigurableApplicationContext context = AppRunner.builder(StubBeans.keyFile()).run()) {
            AppKey key = context.getBean(AppKey.class);
            assertThat(key.value()).isEqualTo(StubBeans.APP_KEY);
            assertThat(key).hasToString("[redacted]");
            assertThat(context.getBean(BridgeEndpoint.class).toString()).doesNotContain(StubBeans.APP_KEY);
        }
    }

    @Test
    void noPropertyOrEnvironmentVariableCanSupplyOrOverrideTheKey() {
        try (ConfigurableApplicationContext context = AppRunner.builder(StubBeans.keyFile(),
            "hue.app-key=from-a-property", "HUE_APP_KEY=from-an-environment-variable", "hue.appKey=other").run()) {
            assertThat(context.getBean(AppKey.class).value()).isEqualTo(StubBeans.APP_KEY);
        }
    }

    @Test
    void theStartupLogAtDebugNeverContainsTheKey() {
        try (LogCapture log = LogCapture.ofRoot()) {
            try (ConfigurableApplicationContext context = AppRunner.builder(StubBeans.keyFile(),
                "logging.level.root=DEBUG").run()) {
                assertThat(context.getBean(AppKey.class).value()).isEqualTo(StubBeans.APP_KEY);
            }
            assertThat(log.events()).isNotEmpty();
            assertThat(log.everything()).noneMatch(line -> line.contains(StubBeans.APP_KEY));
        }
    }

    @Test
    void theDefaultsAreThoseOfTheDocumentedConfiguration() {
        try (ConfigurableApplicationContext context = AppRunner.builder(StubBeans.keyFile()).run()) {
            Environment environment = context.getEnvironment();
            assertThat(environment.getProperty("management.endpoints.web.exposure.include")).isEqualTo("health");
            assertThat(environment.getProperty("springdoc.api-docs.enabled")).isEqualTo("false");
            assertThat(environment.getProperty("spring.application.name")).isEqualTo("hue-service");
        }
    }

    @Test
    void outsideTheTestProfileAMissingConfigYamlStopsStartup() {
        SpringApplicationBuilder builder = new SpringApplicationBuilder(HueServiceApplication.class)
            .profiles("production").properties("hue.server-port=0");
        assertThatThrownBy(() -> builder.run().close()).hasStackTraceContaining("/config/config.yaml");
    }
}
