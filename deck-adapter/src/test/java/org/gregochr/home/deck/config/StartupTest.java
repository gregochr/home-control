package org.gregochr.home.deck.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.gregochr.home.deck.deck.DeckLayout;
import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.deck.testing.FakeCompanionServer;
import org.gregochr.home.platform.client.testing.FakeEventServer;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

/** Startup: what stops it, what the documented defaults are, and that the streams start and stop with it. */
@Tag("spring")
class StartupTest {

    private static final String PORT = "--server.port=0";

    /** Every context's Companion: a local fake, so no test pushes to a real one or waits for a refused port. */
    private static FakeCompanionServer companion;

    @BeforeAll
    static void startTheFakeCompanion() throws IOException {
        companion = new FakeCompanionServer();
    }

    @AfterAll
    static void stopTheFakeCompanion() {
        companion.close();
    }

    private static SpringApplicationBuilder builder(String profile, String... extra) {
        return new SpringApplicationBuilder(DeckAdapterApplication.class).profiles(profile)
            .web(WebApplicationType.SERVLET).properties(extra);
    }

    private static String base(FakeEventServer server) {
        return server.eventsUri().toString().replace("/v1/events", "");
    }

    private static Throwable rootCause(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private static void failsWith(SpringApplicationBuilder builder, String... fragments) {
        assertThatThrownBy(() -> builder.run(PORT).close()).satisfies(failure -> {
            String messages = failure.getMessage() + " " + rootCause(failure).getMessage();
            for (String fragment : fragments) {
                assertThat(messages).contains(fragment);
            }
        });
    }

    private static List<String> servicesAt(FakeEventServer sonos, FakeEventServer hue, String... extra) {
        List<String> properties = new ArrayList<>(List.of("deck.sonos-url=" + base(sonos),
            "deck.hue-url=" + base(hue), "deck.companion-url=" + companion.base()));
        properties.addAll(List.of(extra));
        return properties;
    }

    @Test
    void aBadCompanionHostStopsStartup() {
        failsWith(builder("test", "deck.companion-url=http://localhost:8000"), "deck.companion-url");
    }

    @Test
    void theStreamsOwnClientIdStopsStartup() {
        failsWith(builder("test", "deck.client-id=deck_adapter"), "deck.client-id");
    }

    @Test
    void aClientIdWithAHyphenStopsStartup() {
        failsWith(builder("test", "deck.client-id=my-deck"), "deck.client-id");
    }

    @Test
    void anIpv6LoopbackCompanionStopsStartup() {
        failsWith(builder("test", "deck.companion-url=http://[::1]:8000"), "deck.companion-url");
    }

    @Test
    void aShortResyncPeriodStopsStartup() {
        failsWith(builder("test", "deck.resync-period=1s"), "deck.resync-period");
    }

    @Test
    void tooManyVariablesStopStartup() {
        List<String> properties = new ArrayList<>();
        for (int index = 0; index < 60; index++) {
            properties.add("deck.variables.sonos-rooms[" + index + "]=room" + index);
        }
        failsWith(builder("test", properties.toArray(String[]::new)), "deck.variables");
    }

    @Test
    void outsideTheTestProfileAMissingConfigYamlStopsStartup() {
        assertThatThrownBy(() -> builder("production").run(PORT).close())
            .hasStackTraceContaining("/config/config.yaml");
    }

    @Test
    void theDefaultsAreThoseOfTheDocumentedConfiguration() {
        DeckLayout layout = new Binder(new MapConfigurationPropertySource(Map.of())).bindOrCreate("deck",
            DeckProperties.class).layout();

        assertThat(layout.clientId()).isEqualTo("deck");
        assertThat(layout.companionUrl()).hasToString("http://127.0.0.1:8000");
        assertThat(layout.resyncPeriod()).isEqualTo(Duration.ofSeconds(60));
        assertThat(layout.syncPeriod()).isEqualTo(Duration.ofSeconds(15));
    }

    @Test
    void theApplicationYamlSetsTheDocumentedServerAndManagementDefaults() throws IOException {
        try (FakeEventServer sonos = new FakeEventServer(); FakeEventServer hue = new FakeEventServer();
            ConfigurableApplicationContext context = builder("test").run(servicesArguments(sonos, hue))) {
            Environment environment = context.getEnvironment();
            assertThat(environment.getProperty("management.endpoints.web.exposure.include")).isEqualTo("health");
            assertThat(environment.getProperty("spring.application.name")).isEqualTo("deck-adapter");
            assertThat(environment.getProperty("server.address")).isEqualTo("127.0.0.1");
        }
    }

    private static String[] servicesArguments(FakeEventServer sonos, FakeEventServer hue) {
        List<String> arguments = new ArrayList<>(servicesAt(sonos, hue));
        arguments.add(PORT);
        return arguments.stream().map(argument -> argument.startsWith("--") ? argument : "--" + argument)
            .toArray(String[]::new);
    }

    @Test
    void theStreamsStartWithTheApplicationAndStopWithIt() throws Exception {
        try (FakeEventServer sonos = new FakeEventServer(); FakeEventServer hue = new FakeEventServer()) {
            FakeEventServer.Connection sonosStream;
            FakeEventServer.Connection hueStream;
            try (ConfigurableApplicationContext context = builder("test").run(servicesArguments(sonos, hue))) {
                FakeEventServer.Request first = sonos.awaitRequest(1);
                assertThat(first.line()).startsWith("GET /v1/events");
                assertThat(first.headers()).containsEntry("x-client-id", "deck_adapter");
                assertThat(hue.awaitRequest(1).headers()).containsEntry("x-client-id", "deck_adapter");
                assertThat(context.getBean(StreamLifecycle.class).isRunning()).isTrue();
                sonosStream = sonos.awaitConnection(1);
                hueStream = hue.awaitConnection(1);
            }
            sonosStream.awaitClientGone();
            hueStream.awaitClientGone();
            assertThat(sonos.requests()).hasSize(1);
            assertThat(hue.requests()).hasSize(1);
        }
    }

    @Test
    void aSnapshotFromAServiceReachesItsMirror() throws Exception {
        try (FakeEventServer sonos = new FakeEventServer(); FakeEventServer hue = new FakeEventServer();
            ConfigurableApplicationContext context = builder("test").run(servicesArguments(sonos, hue))) {
            sonos.awaitConnection(1).send(Envelopes.frame("run1", 1, Envelopes.snapshot("sonos", "run1", 1,
                Envelopes.resource("rooms/lounge", Envelopes.SONOS_PLAYING, "null"))));

            Eventually.await("the sonos mirror to hold the snapshot",
                () -> "run1".equals(context.getBean(DeckStreams.class).mirror(ServiceName.SONOS).epoch()));

            assertThat(context.getBean(DeckStreams.class).mirror(ServiceName.HUE).epoch()).isNull();
        }
    }

    @Test
    void onlyHealthIsExposed() throws Exception {
        try (FakeEventServer sonos = new FakeEventServer(); FakeEventServer hue = new FakeEventServer();
            ConfigurableApplicationContext context = builder("test").run(servicesArguments(sonos, hue))) {
            String port = context.getEnvironment().getProperty("local.server.port");
            HttpClient client = HttpClient.newHttpClient();

            for (String path : List.of("/actuator/env", "/actuator/configprops", "/actuator/beans",
                "/actuator/mappings", "/actuator/loggers", "/actuator/heapdump")) {
                HttpResponse<String> response = client.send(HttpRequest.newBuilder(
                    URI.create("http://127.0.0.1:" + port + path)).timeout(TestPatience.NETWORK).build(),
                    HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).as(path).isEqualTo(404);
            }
        }
    }

    @Test
    void healthIsUpAndTheDevicesNameNoAddress() throws Exception {
        try (FakeEventServer sonos = new FakeEventServer(); FakeEventServer hue = new FakeEventServer();
            ConfigurableApplicationContext context = builder("test").run(servicesArguments(sonos, hue))) {
            String port = context.getEnvironment().getProperty("local.server.port");
            HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/actuator/health"))
                    .timeout(TestPatience.NETWORK).build(), HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains("\"UP\"");
            Map<String, Object> devices = context.getBean(DeckStatus.class).devices();
            assertThat(devices).containsOnlyKeys(ServiceName.HUE.wire(), ServiceName.SONOS.wire());
            assertThat(devices.toString()).doesNotContain("http").doesNotContain("127.0.0.1");
        }
    }
}
