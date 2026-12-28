package org.gregochr.home.deck.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.deck.companion.PushStatus;
import org.gregochr.home.deck.companion.Pusher;
import org.gregochr.home.deck.testing.Envelopes;
import org.gregochr.home.deck.testing.FakeCompanionServer;
import org.gregochr.home.deck.testing.FakeEventServer;
import org.gregochr.home.platform.core.testing.Eventually;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/**
 * The adapter starts while the music service is away, over a Companion that keeps the values of an earlier run: not
 * one of an entry's variables may be written, so every key still plays what it says. When the service is back the
 * entries are written, and at every request each one matches or has an empty play body.
 */
@Tag("spring")
class MusicStartAwayTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> ENTRIES = List.of("calm", "dinner");
    private static final Map<String, String> SAVED = Map.of(
        "music_calm_name", "Calm", "music_calm_item", "global-player:station:global_svc_374",
        "music_calm_play", body("global-player", "station", "global_svc_374", "Calm"),
        "music_dinner_name", "Dinner", "music_dinner_item", "apple-music:album:1234567890",
        "music_dinner_play", body("apple-music", "album", "1234567890", "Dinner"));
    private static final Map<String, String> CHANGED_CALM = Map.of(
        "music_calm_name", "Quiet", "music_calm_item", "apple-music:album:42",
        "music_calm_play", body("apple-music", "album", "42", "Quiet"));

    private final Map<String, String> kept = new ConcurrentHashMap<>(SAVED);
    private final List<String> mismatches = new CopyOnWriteArrayList<>();
    private final AtomicBoolean musicBack = new AtomicBoolean();
    private final AtomicBoolean companionDown = new AtomicBoolean();
    private FakeEventServer sonos;
    private FakeEventServer hue;
    private FakeEventServer music;
    private FakeCompanionServer companion;
    private ConfigurableApplicationContext context;

    private static String body(String provider, String type, String id, String name) {
        return "\"item\":{\"provider\":\"" + provider + "\",\"type\":\"" + type + "\",\"id\":\"" + id + "\"},"
            + "\"title\":\"" + name + "\"";
    }

    private static String entry(String name, String provider, String type, String id) {
        return "{\"id\":\"e1\",\"online\":true,\"name\":\"" + name + "\",\"item\":{\"provider\":\"" + provider
            + "\",\"type\":\"" + type + "\",\"id\":\"" + id + "\"},\"shuffle\":null,\"artist\":null,\"art\":null}";
    }

    @BeforeEach
    void startWithTheMusicServiceAway() throws Exception {
        sonos = new FakeEventServer();
        hue = new FakeEventServer();
        music = new FakeEventServer();
        companion = new FakeCompanionServer();
        companion.script(this::keep);
        FakeEventServer.Reply awayOrOpen = (socket, connection) -> (musicBack.get() ? music.stream()
            : FakeEventServer.reset()).serve(socket, connection);
        music.script(Collections.nCopies(200, awayOrOpen).toArray(FakeEventServer.Reply[]::new));
        context = new SpringApplicationBuilder(DeckAdapterApplication.class).profiles("test")
            .web(WebApplicationType.SERVLET).run("--server.port=0", "--deck.sonos-url=" + base(sonos),
                "--deck.hue-url=" + base(hue), "--deck.music-url=" + base(music),
                "--deck.companion-url=" + companion.base(), "--deck.variables.music-entries[0]=calm",
                "--deck.variables.music-entries[1]=dinner");
    }

    @AfterEach
    void stopEverything() throws IOException {
        context.close();
        companion.close();
        music.close();
        hue.close();
        sonos.close();
    }

    private static String base(FakeEventServer server) {
        return server.eventsUri().toString().replace("/v1/events", "");
    }

    /** Companion: keeps what it takes, and notes any moment at which an entry's play body does not match. */
    private FakeCompanionServer.Reply keep(FakeCompanionServer.Request request) {
        if (companionDown.get()) {
            return FakeCompanionServer.status(503);
        }
        String name = request.path().replace("/api/custom-variable/", "").replace("/value", "");
        kept.put(name, JSON.readValue(new String(request.body(), StandardCharsets.UTF_8), String.class));
        for (String key : ENTRIES) {
            Map<String, String> now = set(key);
            if (!now.get("play").isEmpty() && !matches(key, now)) {
                mismatches.add(name + " left " + key + " as " + now);
            }
        }
        return FakeCompanionServer.status(200);
    }

    private Map<String, String> set(String key) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String part : List.of("name", "item", "play")) {
            values.put(part, kept.get("music_" + key + "_" + part));
        }
        return values;
    }

    private static boolean matches(String key, Map<String, String> now) {
        return List.of(SAVED, CHANGED_CALM).stream().anyMatch(version -> now.entrySet().stream()
            .allMatch(value -> value.getValue().equals(version.get("music_" + key + "_" + value.getKey()))));
    }

    private long requests(String path) {
        return companion.requests().stream().filter(request -> request.path().contains(path)).count();
    }

    /** Forgets and sends everything again, and waits until Companion has answered for all of it. */
    private void resyncAndAwaitIt() {
        Pusher pusher = context.getBean(Pusher.class);
        pusher.resync();
        Eventually.await("the resync to have gone through", () -> !pusher.statuses().containsValue(PushStatus.PENDING));
    }

    /** Start-up, three resyncs and Companion going down and coming back, all without the music service. */
    private void liveWithoutTheMusicService() throws Exception {
        Eventually.await("the link to be pushed", () -> requests("music_link") > 0);
        music.awaitRequest(2);
        resyncAndAwaitIt();
        resyncAndAwaitIt();
        companionDown.set(true);
        long refused = requests("_link");
        context.getBean(Pusher.class).resync();
        Eventually.await("a request while Companion is down", () -> requests("_link") > refused);
        companionDown.set(false);
        resyncAndAwaitIt();
        resyncAndAwaitIt();

        assertThat(companion.requests()).noneMatch(request -> request.path().contains("music_calm")
            || request.path().contains("music_dinner"));
        assertThat(kept).containsAllEntriesOf(SAVED);
    }

    private void comeBack(String list, String... entries) throws Exception {
        musicBack.set(true);
        FakeEventServer.Connection stream = music.awaitConnection(1);
        List<String> resources = new ArrayList<>();
        resources.add(Envelopes.resource("library/home",
            "{\"id\":\"l\",\"online\":true,\"list\":\"" + list + "\",\"problems\":[],\"entries\":2}", "null"));
        resources.addAll(List.of(entries));
        stream.send(Envelopes.frame("run1", 1,
            Envelopes.snapshot("music", "run1", 1, resources.toArray(String[]::new))));
    }

    private void awaitWritten(String key, Map<String, String> expected) {
        String play = "music_" + key + "_play";
        Eventually.await(key + " to be written and settled", () -> requests(play) >= 2
            && expected.entrySet().stream().filter(value -> value.getKey().startsWith("music_" + key + "_"))
                .allMatch(value -> value.getValue().equals(kept.get(value.getKey()))));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nothingOfAnEntryIsWrittenUntilTheServiceIsBackAndThenItEndsMatching(boolean changed) throws Exception {
        liveWithoutTheMusicService();
        Map<String, String> expected = new ConcurrentHashMap<>(SAVED);
        if (changed) {
            expected.putAll(CHANGED_CALM);
        }

        comeBack("ok", Envelopes.resource("entries/calm", changed ? entry("Quiet", "apple-music", "album", "42")
            : entry("Calm", "global-player", "station", "global_svc_374"), "null"),
            Envelopes.resource("entries/dinner", entry("Dinner", "apple-music", "album", "1234567890"), "null"));
        awaitWritten("calm", expected);
        awaitWritten("dinner", expected);

        assertThat(kept).containsAllEntriesOf(expected);
        assertThat(mismatches).isEmpty();
    }

    @Test
    void anIncompleteListWithoutAnEntryLeavesThatEntryAsItWas() throws Exception {
        liveWithoutTheMusicService();

        comeBack("incomplete",
            Envelopes.resource("entries/calm", entry("Calm", "global-player", "station", "global_svc_374"), "null"));
        awaitWritten("calm", SAVED);
        resyncAndAwaitIt();

        assertThat(requests("music_dinner")).isZero();
        assertThat(kept).containsAllEntriesOf(SAVED);
        assertThat(mismatches).isEmpty();
    }
}
