package org.gregochr.home.admin.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.gregochr.home.admin.settings.AdminSettings;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.context.servlet.ApplicationServletEnvironment;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * Startup: what stops it, and what it does with the owner's file. Settings go in as command-line arguments, which
 * outrank {@code application.yaml}, so a test can override {@code server.address} the way an environment variable
 * would.
 */
@Tag("spring")
class StartupTest {

    private static ConfigurableApplicationContext start(String profile, boolean randomPort, String... settings) {
        List<String> args = new ArrayList<>();
        if (randomPort) {
            args.add("--server.port=0");
        }
        for (String setting : settings) {
            args.add("--" + setting);
        }
        return new SpringApplicationBuilder(AdminApplication.class).profiles(profile)
            .web(WebApplicationType.SERVLET).run(args.toArray(String[]::new));
    }

    private static ConfigurableApplicationContext start(String... settings) {
        return start("test", true, settings);
    }

    private static Throwable rootCause(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private static void assertStartupFailsIn(String fragment, String profile, String... settings) {
        assertThatThrownBy(() -> start(profile, true, settings).close()).satisfies(failure -> {
            String messages = failure.getMessage() + " " + rootCause(failure).getMessage();
            assertThat(messages).contains(fragment);
        });
    }

    private static void assertStartupFails(String fragment, String... settings) {
        assertStartupFailsIn(fragment, "test", settings);
    }

    @Test
    void theDefaultsStartOnLoopback() {
        try (ConfigurableApplicationContext context = start()) {
            assertThat(context.getBean(AdminSettings.class).refreshSeconds()).isEqualTo(15);
            assertThat(context.getEnvironment().getProperty("server.address")).isEqualTo("127.0.0.1");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.0.0.0", "::", "192.0.2.10", "localhost", "lounge.example", "", "  "})
    void aServerAddressThatIsNotLoopbackStopsStartup(String address) {
        assertStartupFails("server.address must be a loopback", "server.address=" + address);
    }

    @Test
    void anEnvironmentVariableCannotPutTheAppOnTheLan() {
        ApplicationServletEnvironment environment = new ApplicationServletEnvironment();
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
            new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                Map.of("SERVER_ADDRESS", "0.0.0.0")));
        SpringApplicationBuilder builder = new SpringApplicationBuilder(AdminApplication.class).profiles("test")
            .environment(environment);

        assertThatThrownBy(() -> builder.run("--server.port=0").close())
            .hasMessageStartingWith("server.address must be a loopback");
    }

    @Test
    void theOwnersConfigFileCannotPutTheAppOnTheLan(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("config.yaml");
        Files.writeString(file, "server:\n  address: 0.0.0.0\n");

        assertStartupFailsIn("server.address must be a loopback", "default", "admin.config-file=" + file);
    }

    @Test
    void theApplicationJsonCannotPutTheAppOnTheLan() {
        assertStartupFails("server.address must be a loopback",
            "spring.application.json={\"server\":{\"address\":\"0.0.0.0\"}}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "on", "yes", "1", "ON", "Yes"})
    void anAccessLogThatSpringReadsAsOnStopsStartupBecauseItWouldWriteTheArtIds(String value) {
        assertStartupFails("server.tomcat.accesslog.enabled must not be true",
            "server.tomcat.accesslog.enabled=" + value);
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "off", "no", "0"})
    void anAccessLogThatSpringReadsAsOffStarts(String value) {
        try (ConfigurableApplicationContext context = start("server.tomcat.accesslog.enabled=" + value)) {
            assertThat(context.isRunning()).isTrue();
        }
    }

    @Test
    void aSeparateManagementPortNeedsALoopbackAddress() {
        assertStartupFails("management.server.address must be a loopback", "management.server.port=0");
        assertStartupFails("management.server.address must be a loopback", "management.server.port=0",
            "management.server.address=0.0.0.0");
    }

    @Test
    void aSeparateManagementServerOnLoopbackStarts() {
        try (ConfigurableApplicationContext context = start("management.server.port=0",
                "management.server.address=127.0.0.1")) {
            assertThat(context.isRunning()).isTrue();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin.sonos-url=", "admin.hue-url=", "admin.music-url=http://music.example:8785", "admin.sonos-url=http://sonos.example:8781",
        "admin.hue-url=http://user:pw@127.0.0.1:8782", "admin.deck-url=http://deck.example:8783", "admin.refresh=4s",
        "admin.refresh=61s"})
    void aBadSettingStopsStartupAndNamesTheProperty(String setting) {
        assertStartupFails(setting.substring(0, setting.indexOf('=')), setting);
    }

    @Test
    void aBadUrlIsNotQuotedInTheFailure() {
        assertThatThrownBy(() -> start("admin.sonos-url=http://user:secretword@127.0.0.1:8781").close())
            .satisfies(failure -> {
                assertThat(String.valueOf(failure.getMessage())).doesNotContain("secretword");
                assertThat(String.valueOf(rootCause(failure).getMessage())).doesNotContain("secretword");
            });
    }

    @Test
    void aBlankDeckUrlStartsAndHidesTheDeckCard() {
        try (ConfigurableApplicationContext context = start("admin.deck-url=")) {
            assertThat(context.getBean(AdminSettings.class).deck()).isEmpty();
        }
    }

    @Test
    void aBlankMusicUrlStartsAndAConfigFileFromBeforeTheSettingExistedStartsWithTheDefault(@TempDir Path dir)
            throws IOException {
        try (ConfigurableApplicationContext context = start("admin.music-url=")) {
            assertThat(context.getBean(AdminSettings.class).music()).isEmpty();
        }
        Path file = dir.resolve("config.yaml");
        Files.writeString(file, "admin:\n  refresh: 30s\n");

        try (ConfigurableApplicationContext context = start("default", true, "admin.config-file=" + file)) {
            assertThat(context.getBean(AdminSettings.class).music())
                .contains(URI.create("http://127.0.0.1:8785"));
        }
    }

    @Test
    void aSearchHasLongerThanMusicServicesTurnAndItsCallToAppleTogether() {
        // music-service waits at most 2 s for its turn (AppleSearcher.TURN) and gives a call 5 s.
        assertThat(AdminBeans.SEARCH_DEADLINE).isGreaterThan(Duration.ofSeconds(7));
    }

    @Test
    void aMissingConfigFileStopsTheAppOutsideTheTestProfile(@TempDir Path dir) {
        assertStartupFailsIn("absent.yaml", "default", "admin.config-file=" + dir.resolve("absent.yaml"));
    }

    @Test
    void theConfigFileIsReadAndItsAdminSectionApplies(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("config.yaml");
        Files.writeString(file, """
            admin:
              sonos-url: http://127.0.0.1:18781
              hue-url: http://[::1]:18782
              deck-url: ""
              refresh: 30s
            """);

        try (ConfigurableApplicationContext context = start("default", true, "admin.config-file=" + file)) {
            AdminSettings settings = context.getBean(AdminSettings.class);

            assertThat(settings.sonosUrl()).isEqualTo(URI.create("http://127.0.0.1:18781"));
            assertThat(settings.hueUrl().getHost()).isEqualTo("[::1]");
            assertThat(settings.deck()).isEmpty();
            assertThat(settings.refreshSeconds()).isEqualTo(30);
        }
    }

    @Test
    void theServerPortComesFromTheAdminSection(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("config.yaml");
        Files.writeString(file, "admin:\n  server-port: 0\n");

        try (ConfigurableApplicationContext context = start("default", false, "admin.config-file=" + file)) {
            assertThat(context.getEnvironment().getProperty("server.port")).isEqualTo("0");
        }
    }
}
