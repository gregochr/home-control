package org.gregochr.home.deck.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import org.gregochr.home.deck.testing.Envelopes;
import org.gregochr.home.deck.testing.FakeCompanionServer;
import org.gregochr.home.deck.testing.FakeEventServer;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A change in which only {@code reported.unknown} differs makes no request to Companion (ADR-0045), the whole way from
 * the event to the push, for each kind of resource the deck shows. The pusher sends in the order values were offered,
 * so once the request for a later change on the same stream has arrived, one for an earlier change would have.
 */
@Tag("spring")
class UnknownOnlyChangeTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String HUE_ROOM = "{\"online\":true,\"on\":true,\"brightness\":80.0,"
        + "\"activeScene\":\"lounge_relax\",\"snapshotAt\":null}";
    private static final String LIBRARY = "{\"id\":\"l\",\"online\":true,\"list\":\"ok\",\"problems\":[],"
        + "\"entries\":1}";
    private static final String ENTRY = "{\"id\":\"e1\",\"online\":true,\"name\":\"Calm\",\"item\":{\"provider\":"
        + "\"global-player\",\"type\":\"station\",\"id\":\"global_svc_374\"},\"shuffle\":null,\"artist\":null,"
        + "\"art\":null}";

    private FakeEventServer sonos;
    private FakeEventServer hue;
    private FakeEventServer music;
    private FakeCompanionServer companion;
    private ConfigurableApplicationContext context;

    @BeforeEach
    void start() throws Exception {
        sonos = new FakeEventServer();
        hue = new FakeEventServer();
        music = new FakeEventServer();
        companion = new FakeCompanionServer();
        // the timed passes are as rare as they may be set
        context = new SpringApplicationBuilder(DeckAdapterApplication.class).profiles("test")
            .web(WebApplicationType.SERVLET).run("--server.port=0", "--deck.sync-period=30s",
                "--deck.resync-period=10m", "--deck.sonos-url=" + base(sonos), "--deck.hue-url=" + base(hue),
                "--deck.music-url=" + base(music), "--deck.companion-url=" + companion.base(),
                "--deck.variables.hue-rooms[0]=lounge", "--deck.variables.sonos-rooms[0]=lounge",
                "--deck.variables.music-entries[0]=calm");
    }

    @AfterEach
    void stop() throws IOException {
        context.close();
        companion.close();
        music.close();
        hue.close();
        sonos.close();
    }

    private static String base(FakeEventServer server) {
        return server.eventsUri().toString().replace("/v1/events", "");
    }

    /** The reported state with these members named as unknown; none for an empty list. */
    private static String unknowing(String reported, String... members) {
        if (members.length == 0) {
            return reported;
        }
        return reported.substring(0, reported.length() - 1) + ",\"unknown\":" + JSON.writeValueAsString(members) + "}";
    }

    /** What was pushed, apart from the sync times: the timed pass writes them whatever the services say. */
    private List<String> requests() {
        return companion.requests().stream()
            .filter(request -> !request.path().contains("_sync_ts"))
            .map(request -> request.path().replace("/api/custom-variable/", "").replace("/value", "")
                + "=" + JSON.readValue(request.body(), String.class))
            .toList();
    }

    private boolean everyVariableConfirmed() {
        try {
            String port = context.getEnvironment().getProperty("local.server.port");
            String body = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/variables"))
                    .timeout(TestPatience.NETWORK).build(), HttpResponse.BodyHandlers.ofString()).body();
            JsonNode variables = JSON.readTree(body).get("variables");
            return variables.valueStream().allMatch(variable -> "ok".equals(variable.get("status").asString()));
        } catch (IOException e) {
            throw new AssertionError(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    /** Sends the events of one stream, then a change that is pushed, and says what reached Companion. */
    private List<String> pushedBy(FakeEventServer.Connection stream, String service, Map<String, String[]> unknowns,
            String changedPath, String changed) {
        int before = requests().size();
        long seq = 1;
        for (Map.Entry<String, String[]> resource : unknowns.entrySet()) {
            String reported = resource.getValue()[0];
            // unknown appears, changes and goes again
            for (String named : List.of(unknowing(reported, "online"), unknowing(reported, "id", "online"),
                reported)) {
                seq++;
                stream.send(Envelopes.frame("run1", seq,
                    Envelopes.state(service, "run1", seq, resource.getKey(), named, "null")));
            }
        }
        seq++;
        stream.send(Envelopes.frame("run1", seq,
            Envelopes.state(service, "run1", seq, changedPath, changed, "null")));
        Eventually.await("the change to be pushed", () -> requests().size() > before && everyVariableConfirmed());
        return requests().subList(before, requests().size());
    }

    private static void snapshot(FakeEventServer.Connection stream, String service, Map<String, String[]> resources) {
        String[] entries = resources.entrySet().stream()
            .map(entry -> Envelopes.resource(entry.getKey(), entry.getValue()[0], "null")).toArray(String[]::new);
        stream.send(Envelopes.frame("run1", 1, Envelopes.snapshot(service, "run1", 1, entries)));
    }

    @Test
    void aChangeOfUnknownAloneMakesNoRequestAndOneWithAValuePushesThatVariableOnly() throws Exception {
        FakeEventServer.Connection speakers = sonos.awaitConnection(1);
        FakeEventServer.Connection lights = hue.awaitConnection(1);
        FakeEventServer.Connection library = music.awaitConnection(1);
        Map<String, String[]> rooms = Map.of("household/home", new String[] {Envelopes.SONOS_HOME},
            "rooms/lounge", new String[] {Envelopes.SONOS_PLAYING});
        Map<String, String[]> groups = Map.of("bridge/home", new String[] {Envelopes.HUE_HOME},
            "rooms/lounge", new String[] {HUE_ROOM});
        Map<String, String[]> entries = Map.of("library/home", new String[] {LIBRARY},
            "entries/calm", new String[] {ENTRY});
        snapshot(speakers, "sonos", rooms);
        snapshot(lights, "hue", groups);
        snapshot(library, "music", entries);
        Eventually.await("every service's values to be confirmed", () -> requests().contains("hue_room_lounge_on=1")
            && requests().contains("sonos_room_lounge_volume=20") && requests().contains("music_calm_name=Calm")
            && requests().contains("sonos_link=ok") && requests().contains("hue_link=ok")
            && requests().contains("music_link=ok") && everyVariableConfirmed());

        assertThat(pushedBy(speakers, "sonos", rooms, "rooms/lounge",
            unknowing(Envelopes.SONOS_PLAYING.replace("\"volume\":20", "\"volume\":21"), "volume")))
            .containsExactly("sonos_room_lounge_volume=21");
        assertThat(pushedBy(lights, "hue", groups, "rooms/lounge",
            unknowing(HUE_ROOM.replace("80.0", "70.0"), "brightness")))
            .containsExactly("hue_room_lounge_brightness=70");
        assertThat(pushedBy(library, "music", entries, "entries/calm",
            unknowing(ENTRY.replace("Calm", "Dinner"), "artist")))
            // a name is one of the ordered set its button acts on, which is emptied around it
            .containsExactly("music_calm_play=", "music_calm_name=Dinner",
                "music_calm_play=\"item\":{\"provider\":\"global-player\",\"type\":\"station\","
                    + "\"id\":\"global_svc_374\"}");
    }
}
