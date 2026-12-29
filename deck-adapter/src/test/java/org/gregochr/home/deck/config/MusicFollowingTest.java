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
 * The whole adapter with a music service that is missing, there, restarted and there with a wrong list: what reaches
 * Companion, and above all what never does. The pusher sends in the order values were offered, so once a later value
 * has arrived, an earlier clear would have arrived before it.
 */
@Tag("spring")
class MusicFollowingTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String CALM = entry("Calm", "global-player", "station", "global_svc_374");
    private static final String PLAY = "music_calm_play";
    private static final String CALM_PLAY =
        "\"item\":{\"provider\":\"global-player\",\"type\":\"station\",\"id\":\"global_svc_374\"},"
            + "\"title\":\"Calm\"";

    private FakeEventServer sonos;
    private FakeEventServer hue;
    private FakeEventServer music;
    private FakeCompanionServer companion;
    private ConfigurableApplicationContext context;

    private static String entry(String name, String provider, String type, String id) {
        return "{\"id\":\"e1\",\"online\":true,\"name\":\"" + name + "\",\"item\":{\"provider\":\"" + provider
            + "\",\"type\":\"" + type + "\",\"id\":\"" + id + "\"},\"shuffle\":null,\"artist\":null,\"art\":null}";
    }

    private static String library(String list) {
        return "{\"id\":\"l\",\"online\":true,\"list\":\"" + list + "\",\"problems\":[],\"entries\":1}";
    }

    @BeforeEach
    void startTheServers() throws Exception {
        sonos = new FakeEventServer();
        hue = new FakeEventServer();
        music = new FakeEventServer();
        companion = new FakeCompanionServer();
    }

    @AfterEach
    void stopEverything() throws IOException {
        if (context != null) {
            context.close();
        }
        companion.close();
        music.close();
        hue.close();
        sonos.close();
    }

    private void start(String musicUrl) {
        context = new SpringApplicationBuilder(DeckAdapterApplication.class).profiles("test")
            .web(WebApplicationType.SERVLET).run("--server.port=0",
                "--deck.sonos-url=" + base(sonos), "--deck.hue-url=" + base(hue), "--deck.music-url=" + musicUrl,
                "--deck.companion-url=" + companion.base(), "--deck.variables.hue-rooms[0]=lounge",
                "--deck.variables.music-entries[0]=calm", "--deck.variables.music-entries[1]=dinner");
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

    private static void snapshot(FakeEventServer.Connection stream, String epoch, String list, String... entries) {
        String[] resources = new String[entries.length + 1];
        resources[0] = Envelopes.resource("library/home", library(list), "null");
        for (int i = 0; i < entries.length; i++) {
            resources[i + 1] = entries[i];
        }
        stream.send(Envelopes.frame(epoch, 1, Envelopes.snapshot("music", epoch, 1, resources)));
    }

    private static void change(FakeEventServer.Connection stream, String epoch, long seq, String path,
            String reported) {
        stream.send(Envelopes.frame(epoch, seq, Envelopes.state("music", epoch, seq, path, reported, "null")));
    }

    private static String resource(String key, String reported) {
        return Envelopes.resource("entries/" + key, reported, "null");
    }

    private void hueRoom(FakeEventServer.Connection stream, long seq, String reported) {
        stream.send(Envelopes.frame("run1", seq, Envelopes.state("hue", "run1", seq, "rooms/lounge", reported,
            "null")));
    }

    private Map<String, Object> devices() {
        return context.getBean(DeviceStatusProvider.class).devices();
    }

    private String get(String path) throws Exception {
        String port = context.getEnvironment().getProperty("local.server.port");
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .timeout(TestPatience.NETWORK).build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    @Test
    void aMusicServiceThatIsNotThereLeavesWhatCompanionHoldsAndTheOtherServicesWork() throws Exception {
        start("http://127.0.0.1:1");
        FakeEventServer.Connection lights = hue.awaitConnection(1);
        lights.send(Envelopes.frame("run1", 1, Envelopes.snapshot("hue", "run1", 1,
            Envelopes.resource("bridge/home", Envelopes.HUE_HOME, "null"),
            Envelopes.resource("rooms/lounge", Envelopes.HUE_DARK, "null"))));
        awaitBodies("hue_room_lounge_on", "0");
        awaitBodies("music_link", "offline");
        hueRoom(lights, 2, Envelopes.HUE_LIT);
        awaitBodies("hue_room_lounge_on", "0", "1");

        assertThat(companion.requests()).noneMatch(request -> request.path().contains("music_calm")
            || request.path().contains("music_dinner") || request.path().contains("music_online"));
        assertThat(get("/v1/variables")).contains("\"name\":\"" + PLAY + "\",\"status\":\"unpushed\"");
        assertThat(get("/actuator/health")).contains("\"status\":\"UP\"").doesNotContain("DOWN");
        assertThat(devices()).containsKeys("hue", "sonos", "music");
    }

    @Test
    void anEntryIsClearedOnlyWhenItLeavesAListThatIsOk() throws Exception {
        start(base(music));
        FakeEventServer.Connection list = music.awaitConnection(1);
        snapshot(list, "run1", "ok", resource("calm", CALM),
            resource("dinner", entry("Dinner", "apple-music", "album", "1234567890")));
        awaitBodies(PLAY, "", CALM_PLAY);
        awaitBodies("music_dinner_item", "apple-music:album:1234567890");

        list.end();
        FakeEventServer.Connection again = music.awaitConnection(2);
        snapshot(again, "run2", "incomplete");
        change(again, "run2", 2, "library/home", library("stale"));
        change(again, "run2", 3, "entries/dinner", entry("Supper", "apple-music", "album", "1234567890"));
        awaitBodies("music_dinner_name", "Dinner", "Supper");
        assertThat(bodies(PLAY)).containsExactly("", CALM_PLAY);
        assertThat(bodies("music_calm_name")).containsExactly("Calm");
        assertThat(bodies("music_calm_item")).containsExactly("global-player:station:global_svc_374");

        change(again, "run2", 4, "library/home", library("ok"));
        awaitBodies(PLAY, "", CALM_PLAY, "");
        awaitBodies("music_calm_name", "Calm", "");
        awaitBodies("music_calm_item", "global-player:station:global_svc_374", "");

        change(again, "run2", 5, "entries/dinner", "{\"id\":\"e2\",\"online\":false,\"gone\":true}");
        awaitBodies("music_dinner_name", "Dinner", "Supper", "");
    }

    @Test
    void aRenamedEntrysPlayBodyIsEmptiedBeforeItsLabelMovesAndSentAfterIt() throws Exception {
        start(base(music));
        FakeEventServer.Connection list = music.awaitConnection(1);
        snapshot(list, "run1", "ok", resource("calm", CALM));
        awaitBodies(PLAY, "", CALM_PLAY);
        int before = companion.requests().size();

        change(list, "run1", 2, "entries/calm", entry("Quiet", "global-player", "station", "global_svc_374"));
        awaitBodies(PLAY, "", CALM_PLAY, "", CALM_PLAY.replace("\"Calm\"", "\"Quiet\""));

        assertThat(companion.requests().stream().skip(before)
            .filter(request -> request.path().contains("music_calm"))
            .map(request -> request.path().replace("/api/custom-variable/music_calm_", "").replace("/value", "")
                + "=" + JSON.readValue(request.body(), String.class)))
            .containsExactly("play=", "name=Quiet", "play=" + CALM_PLAY.replace("\"Calm\"", "\"Quiet\""));
    }

    @Test
    void stoppingPushesTheMusicLinkAsOfflineAndClearsNothing() throws Exception {
        start(base(music));
        FakeEventServer.Connection list = music.awaitConnection(1);
        snapshot(list, "run1", "ok", resource("calm", CALM));
        awaitBodies(PLAY, "", CALM_PLAY);
        Eventually.await("the link to be ok", () -> bodies("music_link").contains("ok"));

        context.close();

        assertThat(bodies("music_link").getLast()).isEqualTo("offline");
        assertThat(bodies(PLAY)).containsExactly("", CALM_PLAY);
    }
}
