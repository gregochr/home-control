package org.gregochr.home.deck.deck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.regex.Pattern;

import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.deck.testing.Layouts;
import org.junit.jupiter.api.Test;

/** The names: their shape, the longest, and that two different things never share one. */
class VariableNamesTest {

    private static final Pattern SHAPE = Pattern.compile("[a-z0-9_]+");

    @Test
    void everyNameOfTheSampleLayoutIsExactlyThis() {
        assertThat(VariableNames.all(Layouts.sample())).containsExactly("deck_sync_ts", "deck_last_error",
            "hue_online", "hue_link", "hue_sync_ts", "sonos_online", "sonos_link", "sonos_sync_ts",
            "hue_room_lounge_on", "hue_room_lounge_brightness", "hue_zone_guest_room_on",
            "hue_zone_guest_room_brightness", "hue_scene_lounge_relax_active", "hue_scene_guest_room_relax_active",
            "sonos_room_lounge_online", "sonos_room_lounge_playing", "sonos_room_lounge_grouped",
            "sonos_room_lounge_muted", "sonos_room_lounge_volume", "sonos_room_lounge_track",
            "sonos_room_lounge_favourite", "sonos_room_lounge_item", "sonos_room_bed1_online",
            "sonos_room_bed1_playing",
            "sonos_room_bed1_grouped", "sonos_room_bed1_muted", "sonos_room_bed1_volume", "sonos_room_bed1_track",
            "sonos_room_bed1_favourite", "sonos_room_bed1_item");
    }

    @Test
    void theListHasOneNameForEveryVariableTheLayoutCounts() {
        DeckLayout layout = Layouts.sample();
        List<String> names = VariableNames.all(layout);

        assertThat(names).hasSize(layout.variableCount()).doesNotHaveDuplicates()
            .allSatisfy(name -> assertThat(name).matches(SHAPE));
    }

    @Test
    void anEmptyLayoutStillHasTheEightGlobalVariables() {
        assertThat(VariableNames.all(Layouts.of(List.of(), List.of(), List.of(), List.of()))).hasSize(8);
    }

    @Test
    void theServiceNamesAreTheDocumentedOnes() {
        assertThat(VariableNames.online(ServiceName.HUE)).isEqualTo("hue_online");
        assertThat(VariableNames.online(ServiceName.SONOS)).isEqualTo("sonos_online");
        assertThat(VariableNames.link(ServiceName.HUE)).isEqualTo("hue_link");
        assertThat(VariableNames.syncTs(ServiceName.SONOS)).isEqualTo("sonos_sync_ts");
    }

    @Test
    void theLongestNameIsFiftyThreeCharactersAndStillValid() {
        String key = "a".repeat(32);

        String longest = VariableNames.sonosRoomFavourite(key);

        assertThat(longest).hasSize(53).matches(SHAPE);
        assertThat(VariableNames.hueSceneActive(key)).hasSize(49);
        assertThat(VariableNames.all(Layouts.of(List.of(key), List.of(), List.of(), List.of()))).contains(longest);
    }

    @Test
    void aNameWithAnythingOutsideLowercaseLettersDigitsAndUnderscoresIsABug() {
        assertThatThrownBy(() -> VariableNames.hueRoomOn("Lounge")).isInstanceOf(IllegalStateException.class)
            .hasMessageNotContaining("Lounge");
        assertThatThrownBy(() -> VariableNames.sonosRoomTrack("bed-1")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> VariableNames.checked("")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> VariableNames.checked("a".repeat(65))).isInstanceOf(IllegalStateException.class);
        assertThat(VariableNames.checked("a".repeat(64))).hasSize(64);
    }

    @Test
    void noTwoDifferentKindsOrKeysEverShareAName() {
        Random random = new Random(20261209L);
        String[] pieces = {"on", "brightness", "active", "online", "playing", "grouped", "volume", "track", "room",
            "zone", "scene", "hue", "sonos", "_", "a", "b", "1", "x"};
        Map<String, String> owners = new HashMap<>();
        for (int round = 0; round < 3_000; round++) {
            StringBuilder key = new StringBuilder("k");
            int count = 1 + random.nextInt(6);
            for (int piece = 0; piece < count && key.length() < 32; piece++) {
                key.append(pieces[random.nextInt(pieces.length)]);
            }
            String text = key.substring(0, Math.min(32, key.length()));
            for (Map.Entry<String, String> name : namesOf(text).entrySet()) {
                String owner = owners.put(name.getKey(), name.getValue());
                assertThat(owner == null || owner.equals(name.getValue()))
                    .as(name.getKey() + " is " + owner + " and " + name.getValue()).isTrue();
            }
        }
    }

    private static Map<String, String> namesOf(String key) {
        Map<String, String> names = new HashMap<>();
        List<String> kinds = new ArrayList<>(List.of("room-on", "room-brightness", "zone-on", "zone-brightness",
            "scene", "s-online", "s-playing", "s-grouped", "s-muted", "s-volume", "s-track", "s-favourite", "s-item"));
        List<String> produced = List.of(VariableNames.hueRoomOn(key), VariableNames.hueRoomBrightness(key),
            VariableNames.hueZoneOn(key), VariableNames.hueZoneBrightness(key), VariableNames.hueSceneActive(key),
            VariableNames.sonosRoomOnline(key), VariableNames.sonosRoomPlaying(key),
            VariableNames.sonosRoomGrouped(key), VariableNames.sonosRoomMuted(key),
            VariableNames.sonosRoomVolume(key), VariableNames.sonosRoomTrack(key),
            VariableNames.sonosRoomFavourite(key), VariableNames.sonosRoomItem(key));
        for (int index = 0; index < kinds.size(); index++) {
            names.put(produced.get(index), kinds.get(index) + ":" + key);
        }
        for (String fixed : VariableNames.all(Layouts.of(List.of(), List.of(), List.of(), List.of()))) {
            names.put(fixed, "fixed:" + fixed);
        }
        return names;
    }
}
