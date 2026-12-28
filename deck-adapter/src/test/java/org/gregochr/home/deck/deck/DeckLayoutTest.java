package org.gregochr.home.deck.deck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.deck.deck.DeckLayout.Raw;
import org.gregochr.home.deck.events.ServiceName;
import org.junit.jupiter.api.Test;

/** Every startup rule of the deck section, each with the property named in its message and no URL in it. */
class DeckLayoutTest {

    private static final String SECRET = "192.0.2.99";

    private static Raw valid() {
        return new Raw("http://127.0.0.1:8000", "http://127.0.0.1:8781", "http://127.0.0.1:8782", "deck",
            Duration.ofSeconds(60), Duration.ofSeconds(15), List.of("lounge"), List.of("lounge", "bed1"),
            List.of("guest_room"), List.of("lounge_relax"), "", List.of());
    }

    private static Raw with(String companion, String sonos, String hue, String clientId) {
        Raw base = valid();
        return new Raw(companion, sonos, hue, clientId, base.resyncPeriod(), base.syncPeriod(), base.sonosRooms(),
            base.hueRooms(), base.hueZones(), base.hueScenes(), base.musicUrl(), base.musicEntries());
    }

    private static Raw periods(Duration resync, Duration sync) {
        Raw base = valid();
        return new Raw(base.companionUrl(), base.sonosUrl(), base.hueUrl(), base.clientId(), resync, sync,
            base.sonosRooms(), base.hueRooms(), base.hueZones(), base.hueScenes(), base.musicUrl(),
            base.musicEntries());
    }

    private static Raw keys(List<String> sonos, List<String> rooms, List<String> zones, List<String> scenes) {
        Raw base = valid();
        return new Raw(base.companionUrl(), base.sonosUrl(), base.hueUrl(), base.clientId(), base.resyncPeriod(),
            base.syncPeriod(), sonos, rooms, zones, scenes, base.musicUrl(), base.musicEntries());
    }

    private static void rejects(Raw raw, String... fragments) {
        assertThatThrownBy(() -> DeckLayout.parse(raw)).isInstanceOf(IllegalArgumentException.class)
            .satisfies(failure -> {
                for (String fragment : fragments) {
                    assertThat(failure.getMessage()).contains(fragment);
                }
                assertThat(failure.getMessage()).doesNotContain("http://").doesNotContain("127.0.0.1:8")
                    .doesNotContain(SECRET);
            });
    }

    @Test
    void aValidExampleLoads() {
        DeckLayout layout = DeckLayout.parse(valid());

        assertThat(layout.companionUrl()).hasToString("http://127.0.0.1:8000");
        assertThat(layout.sonosUrl()).hasToString("http://127.0.0.1:8781");
        assertThat(layout.hueUrl()).hasToString("http://127.0.0.1:8782");
        assertThat(layout.clientId()).isEqualTo("deck");
        assertThat(layout.resyncPeriod()).isEqualTo(Duration.ofSeconds(60));
        assertThat(layout.syncPeriod()).isEqualTo(Duration.ofSeconds(15));
        assertThat(layout.eventsUri(ServiceName.HUE)).hasToString("http://127.0.0.1:8782/v1/events");
        assertThat(layout.eventsUri(ServiceName.SONOS)).hasToString("http://127.0.0.1:8781/v1/events");
        assertThat(layout.resourcePaths(ServiceName.HUE)).containsExactly("rooms/lounge", "rooms/bed1",
            "zones/guest_room");
        assertThat(layout.resourcePaths(ServiceName.SONOS)).containsExactly("rooms/lounge");
        assertThat(layout.variableCount()).isEqualTo(8 + 8 + 2 * 3 + 1);
    }

    @Test
    void aTrailingSlashIsAcceptedAndDropped() {
        DeckLayout layout = DeckLayout.parse(with("http://127.0.0.1:8000/", "http://127.0.0.1:8781/",
            "http://127.0.0.1:8782/", "deck"));

        assertThat(layout.eventsUri(ServiceName.HUE)).hasToString("http://127.0.0.1:8782/v1/events");
    }

    @Test
    void aUrlWithoutAPortAndAHostNameAreAcceptedForTheServices() {
        DeckLayout layout = DeckLayout.parse(with("http://127.0.0.1", "http://localhost:8781",
            "http://127.0.0.1:8782", "deck"));

        assertThat(layout.sonosUrl().getHost()).isEqualTo("localhost");
    }

    @Test
    void everyBadUrlNamesItsPropertyAndNeverTheValue() {
        for (String bad : new String[] {null, "", "not a url", "https://" + SECRET + ":8781", "ftp://" + SECRET,
            "http://user@" + SECRET + ":8781", "http://" + SECRET + ":8781/path", "http://" + SECRET + ":8781?x=1",
            "http://" + SECRET + ":8781#frag", "/just/a/path", "http://:8781"}) {
            rejects(with("http://127.0.0.1:8000", bad, "http://127.0.0.1:8782", "deck"), "deck.sonos-url");
            rejects(with("http://127.0.0.1:8000", "http://127.0.0.1:8781", bad, "deck"), "deck.hue-url");
            rejects(with(bad, "http://127.0.0.1:8781", "http://127.0.0.1:8782", "deck"), "deck.companion-url");
        }
    }

    @Test
    void companionMustBeTheLoopbackLiteralExactly() {
        rejects(with("http://localhost:8000", "http://127.0.0.1:8781", "http://127.0.0.1:8782", "deck"),
            "deck.companion-url", "127.0.0.1");
        rejects(with("http://[::1]:8000", "http://127.0.0.1:8781", "http://127.0.0.1:8782", "deck"),
            "deck.companion-url");
        rejects(with("http://" + SECRET + ":8000", "http://127.0.0.1:8781", "http://127.0.0.1:8782", "deck"),
            "deck.companion-url");
    }

    @Test
    void theClientIdMustBeAKeyAndNotTheStreamsOwn() {
        rejects(with("http://127.0.0.1:8000", "http://127.0.0.1:8781", "http://127.0.0.1:8782", "deck_adapter"),
            "deck.client-id", "deck_adapter");
        rejects(with("http://127.0.0.1:8000", "http://127.0.0.1:8781", "http://127.0.0.1:8782", "deck-buttons"),
            "deck.client-id");
        rejects(with("http://127.0.0.1:8000", "http://127.0.0.1:8781", "http://127.0.0.1:8782", "Deck"),
            "deck.client-id");
        rejects(with("http://127.0.0.1:8000", "http://127.0.0.1:8781", "http://127.0.0.1:8782", null),
            "deck.client-id");
        rejects(with("http://127.0.0.1:8000", "http://127.0.0.1:8781", "http://127.0.0.1:8782", "d".repeat(33)),
            "deck.client-id");
        assertThat(DeckLayout.parse(with("http://127.0.0.1:8000", "http://127.0.0.1:8781", "http://127.0.0.1:8782",
            "d".repeat(32))).clientId()).hasSize(32);
    }

    @Test
    void thePeriodsHaveBounds() {
        rejects(periods(Duration.ofSeconds(9), Duration.ofSeconds(15)), "deck.resync-period");
        rejects(periods(Duration.ofMinutes(10).plusSeconds(1), Duration.ofSeconds(15)), "deck.resync-period");
        rejects(periods(Duration.ofSeconds(60), Duration.ofSeconds(4)), "deck.sync-period");
        rejects(periods(Duration.ofSeconds(60), Duration.ofSeconds(31)), "deck.sync-period");
        rejects(periods(null, Duration.ofSeconds(15)), "deck.resync-period");
        rejects(periods(Duration.ofSeconds(60), null), "deck.sync-period");
        assertThat(DeckLayout.parse(periods(Duration.ofSeconds(10), Duration.ofSeconds(5))).syncPeriod())
            .isEqualTo(Duration.ofSeconds(5));
        assertThat(DeckLayout.parse(periods(Duration.ofMinutes(10), Duration.ofSeconds(30))).resyncPeriod())
            .isEqualTo(Duration.ofMinutes(10));
    }

    @Test
    void everyKeyMustBeValidAndAppearOnceInItsList() {
        rejects(keys(List.of("Lounge"), List.of(), List.of(), List.of()), "deck.variables.sonos-rooms[0]");
        rejects(keys(List.of(), List.of("lounge", "bad-key"), List.of(), List.of()), "deck.variables.hue-rooms[1]");
        rejects(keys(List.of(), List.of(), List.of("zone", "zone"), List.of()), "deck.variables.hue-zones[1]",
            "twice");
        rejects(keys(List.of(), List.of(), List.of(), java.util.Arrays.asList("ok", null)),
            "deck.variables.hue-scenes[1]");
        assertThat(DeckLayout.parse(keys(List.of("a"), List.of("a"), List.of("a"), List.of("a"))).hueScenes())
            .containsExactly("a");
    }

    @Test
    void theNumberOfVariablesIsBounded() {
        List<String> many = new ArrayList<>();
        for (int index = 0; index < 31; index++) {
            many.add("room" + index);
        }

        DeckLayout atTheLimit = DeckLayout.parse(keys(many.subList(0, 31), List.of(), List.of(), List.of()));
        assertThat(atTheLimit.variableCount()).isEqualTo(8 + 8 * 31);
        rejects(keys(many.subList(0, 31), List.of("x", "y"), List.of(), List.of()), "deck.variables", "256");
        assertThat(DeckLayout.MAX_VARIABLES).isEqualTo(256);
    }

    @Test
    void theStreamsOwnClientIdIsAFixedKey() {
        assertThat(DeckLayout.STREAM_CLIENT_ID).isEqualTo("deck_adapter");
    }

    @Test
    void exactlyTheMostVariablesIsAcceptedAndOneMoreIsNot() {
        List<String> sonos = new ArrayList<>();
        for (int index = 0; index < 31; index++) {
            sonos.add("room" + index);
        }
        DeckLayout atTheLimit = DeckLayout.parse(keys(sonos, List.of(), List.of(), List.of()));

        assertThat(atTheLimit.variableCount()).isEqualTo(DeckLayout.MAX_VARIABLES);
        rejects(keys(sonos, List.of(), List.of(), List.of("a")), "deck.variables", "257");
    }

    @Test
    void aBaseUrlMayEndInASlashButHasNoOtherPath() {
        DeckLayout layout = DeckLayout.parse(with("http://127.0.0.1:8000/", "http://127.0.0.1:8781/",
            "http://127.0.0.1:8782/", "deck"));

        assertThat(layout.eventsUri(ServiceName.SONOS)).hasToString("http://127.0.0.1:8781/v1/events");
        assertThat(layout.eventsUri(ServiceName.HUE)).hasToString("http://127.0.0.1:8782/v1/events");
        assertThat(layout.companionUrl()).hasToString("http://127.0.0.1:8000");
        rejects(with("http://127.0.0.1:8000", "http://127.0.0.1:8781/v1", "http://127.0.0.1:8782", "deck"),
            "deck.sonos-url");
        rejects(with("http://127.0.0.1:8000", "http://127.0.0.1:8781", "http://127.0.0.1:8782//", "deck"),
            "deck.hue-url");
    }

    @Test
    void aMissingClientIdOrUrlIsRejectedByName() {
        rejects(with("http://127.0.0.1:8000", "http://127.0.0.1:8781", "http://127.0.0.1:8782", null),
            "deck.client-id");
        rejects(with(null, "http://127.0.0.1:8781", "http://127.0.0.1:8782", "deck"), "deck.companion-url");
        rejects(with("http://127.0.0.1:8000", null, "http://127.0.0.1:8782", "deck"), "deck.sonos-url");
        rejects(with("http://127.0.0.1:8000", "http://127.0.0.1:8781", null, "deck"), "deck.hue-url");
        rejects(periods(null, Duration.ofSeconds(15)), "deck.resync-period");
    }

    @Test
    void theMusicServiceIsOptionalAndBlankMeansNoThirdStream() {
        for (String url : java.util.Arrays.asList("", "  ", null)) {
            DeckLayout layout = DeckLayout.parse(music(url, List.of()));

            assertThat(layout.musicUrl()).as(url).isNull();
            assertThat(layout.services()).containsExactly(ServiceName.HUE, ServiceName.SONOS);
            assertThat(VariableNames.all(layout)).noneMatch(name -> name.startsWith("music_"));
        }
    }

    @Test
    void aMusicUrlAddsItsStreamAndItsEntries() {
        DeckLayout layout = DeckLayout.parse(music("http://127.0.0.1:8785/", List.of("calm")));

        assertThat(layout.services()).containsExactly(ServiceName.HUE, ServiceName.SONOS, ServiceName.MUSIC);
        assertThat(layout.eventsUri(ServiceName.MUSIC)).isEqualTo(URI.create("http://127.0.0.1:8785/v1/events"));
        assertThat(layout.resourcePaths(ServiceName.MUSIC)).containsExactly("entries/calm");
        assertThat(layout.variableCount()).isEqualTo(DeckLayout.parse(valid()).variableCount() + 3 + 3);
    }

    @Test
    void entriesNeedAUrlAndTheirKeysAreChecked() {
        rejects(music("", List.of("calm")), "deck.variables.music-entries", "deck.music-url");
        rejects(music("ftp://127.0.0.1", List.of()), "deck.music-url");
        rejects(music("http://127.0.0.1:8785", List.of("Not A Key")), "deck.variables.music-entries[0]");
        rejects(music("http://127.0.0.1:8785", List.of("calm", "calm")), "deck.variables.music-entries[1]");
    }

    @Test
    void theMusicVariablesCountTowardsTheMost() {
        List<String> entries = java.util.stream.IntStream.range(0, 90).mapToObj(index -> "e" + index).toList();

        rejects(music("http://127.0.0.1:8785", entries), "256");
    }

    @Test
    void exactlyTheMostVariablesWithMusicEntriesIsAcceptedAndOneMoreIsNot() {
        List<String> entries = java.util.stream.IntStream.range(0, 81).mapToObj(index -> "e" + index).toList();
        Raw base = music("http://127.0.0.1:8785", entries);

        assertThat(DeckLayout.parse(scenes(base, List.of("a", "b"))).variableCount())
            .isEqualTo(DeckLayout.MAX_VARIABLES);
        rejects(scenes(base, List.of("a", "b", "c")), "deck.variables", "257");
    }

    private static Raw scenes(Raw base, List<String> scenes) {
        return new Raw(base.companionUrl(), base.sonosUrl(), base.hueUrl(), base.clientId(), base.resyncPeriod(),
            base.syncPeriod(), List.of(), List.of(), List.of(), scenes, base.musicUrl(), base.musicEntries());
    }

    private static Raw music(String url, List<String> entries) {
        Raw base = valid();
        return new Raw(base.companionUrl(), base.sonosUrl(), base.hueUrl(), base.clientId(), base.resyncPeriod(),
            base.syncPeriod(), base.sonosRooms(), base.hueRooms(), base.hueZones(), base.hueScenes(), url, entries);
    }
}
