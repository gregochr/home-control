package org.gregochr.home.deck.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.client.testing.Envelopes.Cmd;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.deck.testing.FakeCompanionServer;
import org.gregochr.home.platform.client.testing.FakeEventServer;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.web.spi.DeviceStatusProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/**
 * The whole adapter against two fake event streams and a fake Companion, all on loopback: what a device change
 * becomes on the wire to Companion, the deck's own failures showing and clearing, a service going away, and the
 * shutdown push. Nothing here knows how the adapter is wired.
 */
@Tag("spring")
class VariablesEndToEndTest {

    private static final String PROBLEM = "urn:home-control:problem:device-offline";
    private static final String HUE_ROOM_ON = "hue_room_lounge_on";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private FakeEventServer sonos;
    private FakeEventServer hue;
    private FakeCompanionServer companion;
    private ConfigurableApplicationContext context;
    private FakeEventServer.Connection hueStream;
    private FakeEventServer.Connection sonosStream;

    @BeforeEach
    void startEverything() throws Exception {
        sonos = new FakeEventServer();
        hue = new FakeEventServer();
        companion = new FakeCompanionServer();
        context = new SpringApplicationBuilder(DeckAdapterApplication.class).profiles("test")
            .web(WebApplicationType.SERVLET).run("--server.port=0",
                "--deck.sonos-url=" + base(sonos), "--deck.hue-url=" + base(hue),
                "--deck.companion-url=" + companion.base(), "--deck.variables.hue-rooms[0]=lounge",
                "--deck.variables.sonos-rooms[0]=lounge");
        hueStream = hue.awaitConnection(1);
        sonosStream = sonos.awaitConnection(1);
    }

    @AfterEach
    void stopEverything() throws IOException {
        context.close();
        companion.close();
        hue.close();
        sonos.close();
    }

    private static String base(FakeEventServer server) {
        return server.eventsUri().toString().replace("/v1/events", "");
    }

    private List<String> bodies(String variable) {
        String path = "/api/custom-variable/" + variable + "/value";
        return companion.requests().stream().filter(request -> request.path().equals(path))
            .map(request -> JSON.readValue(request.body(), String.class)).toList();
    }

    private void awaitBodies(String variable, String... expected) {
        Eventually.await(variable + " to have been pushed as " + List.of(expected),
            () -> bodies(variable).equals(List.of(expected)));
    }

    private void hueSnapshot() {
        hueStream.send(Envelopes.frame("run1", 1, Envelopes.snapshot("hue", "run1", 1,
            Envelopes.resource("bridge/home", Envelopes.HUE_HOME, "null"),
            Envelopes.resource("rooms/lounge", Envelopes.HUE_DARK, "null"))));
    }

    private String get(String path, String... headers) throws Exception {
        String port = context.getEnvironment().getProperty("local.server.port");
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .timeout(TestPatience.NETWORK);
        if (headers.length > 0) {
            request.header(headers[0], headers[1]);
        }
        HttpResponse<String> response = HttpClient.newHttpClient().send(request.build(),
            HttpResponse.BodyHandlers.ofString());
        return response.statusCode() + " " + response.body();
    }

    @Test
    void aHueSnapshotAndAChangeReachCompanionAsOnePostPerChangedVariable() {
        hueSnapshot();
        awaitBodies(HUE_ROOM_ON, "0");
        awaitBodies("hue_room_lounge_brightness", "0");
        awaitBodies("hue_online", "1");
        Eventually.await("hue_link to be ok", () -> bodies("hue_link").contains("ok"));

        hueStream.send(Envelopes.frame("run1", 2, Envelopes.state("hue", "run1", 2, "rooms/lounge",
            Envelopes.HUE_LIT, "null")));

        awaitBodies(HUE_ROOM_ON, "0", "1");
        awaitBodies("hue_room_lounge_brightness", "0", "80");
        assertThat(bodies("hue_online")).as("unchanged, so not pushed again").containsExactly("1");
    }

    @Test
    void theVariableListShowsThePushStatusAndNeverAValue() throws Exception {
        hueSnapshot();
        awaitBodies(HUE_ROOM_ON, "0");
        Eventually.await("the push to be confirmed", () -> {
            try {
                return get("/v1/variables").contains("\"name\":\"" + HUE_ROOM_ON + "\",\"status\":\"ok\"");
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });

        String listing = get("/v1/variables");

        assertThat(listing).startsWith("200 ").contains("\"name\":\"deck_sync_ts\"")
            .contains("\"name\":\"sonos_room_lounge_track\"").doesNotContain("80");
        assertThat(get("/v1/variables", "Origin", "http://127.0.0.1:8783")).startsWith("403 ");
    }

    @Test
    void theDecksOwnFailureShowsAndAnotherClientsDoesNot() {
        hueSnapshot();
        String now = Instant.now().toString();
        hueStream.send(Envelopes.frame("run1", 2, Envelopes.command("hue", "run1", 2, "rooms/lounge",
            new Cmd("toggle", "failed", "cinelight", PROBLEM, now))));
        hueStream.send(Envelopes.frame("run1", 3, Envelopes.command("hue", "run1", 3, "rooms/lounge",
            new Cmd("toggle", "failed", "deck", PROBLEM, Instant.now().toString()))));

        Eventually.await("the deck's own failure to show", () -> bodies("deck_last_error")
            .contains("lounge toggle: device-offline"));

        assertThat(bodies("deck_last_error")).as("nothing of the other client's was ever shown")
            .containsOnly("", "lounge toggle: device-offline");
    }

    @Test
    void aServiceThatGoesAwayShowsOffline() throws Exception {
        sonosStream.send(Envelopes.frame("run1", 1, Envelopes.snapshot("sonos", "run1", 1,
            Envelopes.resource("household/home", Envelopes.SONOS_HOME, "null"),
            Envelopes.resource("rooms/lounge", Envelopes.SONOS_PLAYING, "null"))));
        Eventually.await("sonos_link to be ok", () -> bodies("sonos_link").contains("ok"));
        Eventually.await("sonos_sync_ts to be pushed", () -> !bodies("sonos_sync_ts").isEmpty());

        sonosStream.end();

        Eventually.await("sonos_link to be offline again", () -> {
            List<String> links = bodies("sonos_link");
            return links.indexOf("ok") >= 0 && links.getLast().equals("offline");
        });
        assertThat(bodies("sonos_link")).doesNotContain("stale");
        assertThat(context.getBean(DeviceStatusProvider.class).devices()).containsKeys("hue", "sonos", "companion");
    }

    @Test
    void healthReportsCompanionAsCountsAndAFlagOnly() {
        hueSnapshot();
        awaitBodies(HUE_ROOM_ON, "0");
        Eventually.await("the pushes to be confirmed", () ->
            context.getBean(DeviceStatusProvider.class).devices().get("companion") instanceof Map<?, ?> report
                && "yes".equals(report.get("reachable")));

        Object report = context.getBean(DeviceStatusProvider.class).devices().get("companion");

        assertThat(report).asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
            .containsKeys("reachable", "pending", "missing", "parked");
        assertThat(report.toString()).doesNotContain("127.0.0.1").doesNotContain("http");
    }

    @Test
    void stoppingTheApplicationPushesBothLinksAsOfflineLast() {
        hueSnapshot();
        sonosStream.send(Envelopes.frame("run1", 1, Envelopes.snapshot("sonos", "run1", 1,
            Envelopes.resource("household/home", Envelopes.SONOS_HOME, "null"))));
        Eventually.await("both links to be ok", () -> bodies("hue_link").contains("ok")
            && bodies("sonos_link").contains("ok"));

        context.close();

        assertThat(bodies("hue_link").getLast()).isEqualTo("offline");
        assertThat(bodies("sonos_link").getLast()).isEqualTo("offline");
    }

    private static final String TRACK = "{\"online\":true,\"apiDisabled\":false,\"coordinator\":\"lounge\","
        + "\"members\":[\"lounge\"],\"playback\":\"PLAYING\",\"volume\":20,\"muted\":false,"
        + "\"fixedVolume\":false,\"track\":{\"title\":\"Zxq Title 7731\",\"artist\":\"Zxq Artist 7731\"},"
        + "\"streamTitle\":\"Zxq Stream 7731\",\"source\":\"queue\"}";

    @Test
    void noLogLineCarriesAValueATrackAStreamTitleOrTheAddressOfCompanion() {
        try (LogCapture log = new LogCapture()) {
            hueSnapshot();
            awaitBodies(HUE_ROOM_ON, "0");
            sonosStream.send(Envelopes.frame("run1", 1, Envelopes.snapshot("sonos", "run1", 1,
                Envelopes.resource("household/home", Envelopes.SONOS_HOME, "null"),
                Envelopes.resource("rooms/lounge", TRACK, "null"))));
            awaitBodies("sonos_room_lounge_track", "Zxq Artist 7731 \u2013 Zxq Title 7731");
            hueStream.send(Envelopes.frame("run1", 2, Envelopes.command("hue", "run1", 2, "rooms/lounge",
                new Cmd("toggle", "failed", "deck", PROBLEM, Instant.now().toString()))));
            Eventually.await("the error to show", () -> bodies("deck_last_error")
                .contains("lounge toggle: device-offline"));

            assertThat(log.everything()).isNotEmpty().noneMatch(line -> line.contains("lounge toggle"))
                .noneMatch(line -> line.contains("Zxq")).noneMatch(line -> line.contains("7731"))
                .noneMatch(line -> line.contains(companion.base().toString()));
        }
    }
}
