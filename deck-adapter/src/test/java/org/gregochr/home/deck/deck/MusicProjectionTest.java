package org.gregochr.home.deck.deck;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.deck.events.MusicEntryView;
import org.gregochr.home.deck.events.MusicHomeView;
import org.gregochr.home.deck.events.View;
import org.gregochr.home.deck.testing.Layouts;
import org.gregochr.home.platform.core.media.MusicItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The music variables (docs/STEP-12B.md section 5): what each entry gives, and above all when a variable is emptied:
 * only when the entry has been removed from a list that is {@code ok}.
 */
class MusicProjectionTest {

    private static final String PLAYLIST = "pl.0123456789abcdef0123456789abcdef";
    private static final MusicItem DINNER = new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.PLAYLIST,
        PLAYLIST);
    private static final MusicItem CALM = new MusicItem(MusicItem.Provider.GLOBAL_PLAYER, MusicItem.Type.STATION,
        "global_svc_374");

    private final VariableProjector projector = new VariableProjector(Layouts.music("calm", "dinner"));

    private static Map<String, View> views(String list, Map<String, View> entries) {
        Map<String, View> views = new HashMap<>(entries);
        if (list != null) {
            views.put("library/home", new MusicHomeView(true, list));
        }
        return views;
    }

    private static MusicEntryView entry(String name, MusicItem item, Boolean shuffle) {
        return new MusicEntryView(false, name, item, shuffle);
    }

    private static Map<String, String> emptied(String... keys) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String key : keys) {
            values.put("music_" + key + "_name", "");
            values.put("music_" + key + "_item", "");
            values.put("music_" + key + "_play", "");
        }
        return values;
    }

    @Test
    void anEntryGivesItsLabelItsItemAndThePlayPartOfABody() {
        Map<String, String> values = projector.music(views("ok", Map.of(
            "entries/calm", entry("Calm", CALM, null), "entries/dinner", entry("Dinner", DINNER, true))));

        assertThat(values).containsExactlyInAnyOrderEntriesOf(Map.of("music_online", "1",
            "music_calm_name", "Calm",
            "music_calm_item", "global-player:station:global_svc_374",
            "music_calm_play",
            "\"item\":{\"provider\":\"global-player\",\"type\":\"station\",\"id\":\"global_svc_374\"},"
                + "\"title\":\"Calm\"",
            "music_dinner_name", "Dinner",
            "music_dinner_item", "apple-music:playlist:" + PLAYLIST,
            "music_dinner_play", "\"item\":{\"provider\":\"apple-music\",\"type\":\"playlist\",\"id\":\""
                + PLAYLIST + "\"},\"title\":\"Dinner\",\"shuffle\":true"));
    }

    @Test
    void anEntryWithANameButNoItemOrTheOtherWayRoundIsNotWritten() {
        Map<String, String> values = projector.music(views("ok", Map.of(
            "entries/calm", entry("Calm", null, null), "entries/dinner", entry(null, DINNER, null))));

        assertThat(values).containsExactlyEntriesOf(Map.of("music_online", "1"));
    }

    private String play(String name, Boolean shuffle) {
        return projector.music(views("ok", Map.of("entries/calm", entry(name, CALM, shuffle)))).get("music_calm_play");
    }

    private static final String ITEM_PART =
        "\"item\":{\"provider\":\"global-player\",\"type\":\"station\",\"id\":\"global_svc_374\"}";

    @ParameterizedTest
    @ValueSource(strings = {"Calm", "Café Ωmega 2", "東京 ٤٢", "Rock 'n' Roll", "Drum-n-Bass", "R&B", "Mr. Chill",
        "Sun, Sea", "Go!", "A+B", "Hits (UK)", "Calm: Evenings", "AC/DC"})
    void aNameOfLettersDigitsSpacesAndPlainPunctuationIsTheTitle(String name) {
        assertThat(play(name, null)).isEqualTo(ITEM_PART + ",\"title\":\"" + name + "\"");
    }

    @Test
    void theTitleIsTrimmedAndComesBeforeShuffle() {
        assertThat(play("  Calm  ", false)).isEqualTo(ITEM_PART + ",\"title\":\"Calm\",\"shuffle\":false");
    }

    /** The name judged here is the one served, which the deck's reader passes on as it is (ViewReaderTest). */
    @ParameterizedTest
    @ValueSource(strings = {"$(custom:x)", "Say \"hi\"", "back\\slash", "Party \uD83C\uDF89", "\uD835\uDC00 bold",
        "lone \uD800", "Fifty $", "[Live]", "{Live}", "Tab\there", "Line\nbreak", "bidi \u202E over",
        "mark \u200E here", "no\u00A0break", "Under_score", "Why?", "100%", "Cafe\u0301", "", "   "})
    void aNameWithAnythingElseGivesNoTitleAtAll(String name) {
        assertThat(play(name, true)).isEqualTo(ITEM_PART + ",\"shuffle\":true");
    }

    @Test
    void aNameLongerThanTheServicesTitleLimitGivesNoTitle() {
        assertThat(play("a".repeat(200), null)).isEqualTo(ITEM_PART + ",\"title\":\"" + "a".repeat(200) + "\"");
        assertThat(play("a".repeat(201), null)).isEqualTo(ITEM_PART);
    }

    @Test
    void shuffleOffIsSaidAndAHostileNameIsNeverInThePlayPart() {
        Map<String, String> values = projector.music(views("ok", Map.of(
            "entries/dinner", entry("Say \"hi\" $(custom:x) and a very long name that goes on and on", DINNER,
                false))));

        assertThat(values.get("music_dinner_play")).endsWith("},\"shuffle\":false").doesNotContain("hi");
        assertThat(values.get("music_dinner_name")).doesNotContain("$(").hasSizeLessThanOrEqualTo(40);
    }

    @Test
    void anEntryRemovedFromAListThatIsOkEmptiesItsVariables() {
        Map<String, String> expected = emptied("calm", "dinner");
        expected.put("music_online", "1");

        assertThat(projector.music(views("ok", Map.of()))).containsExactlyInAnyOrderEntriesOf(expected);
        assertThat(projector.music(views("ok",
            Map.of("entries/calm", new MusicEntryView(true, null, null, null)))))
            .containsExactlyInAnyOrderEntriesOf(expected);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"stale", "incomplete", "OK", ""})
    void anythingButAnOkListEmptiesNothing(String list) {
        for (Map<String, View> entries : List.<Map<String, View>>of(Map.of(),
            Map.of("entries/calm", new MusicEntryView(true, null, null, null)))) {
            assertThat(projector.music(views(list, entries))).containsOnlyKeys("music_online");
        }
    }

    @Test
    void anEntryThatIsThereIsWrittenWhateverTheListSays() {
        assertThat(projector.music(views("incomplete", Map.of("entries/calm", entry("Calm", CALM, null)))))
            .containsOnlyKeys("music_online", "music_calm_name", "music_calm_item", "music_calm_play");
    }

    @Test
    void anEntryThatCannotBeReadWholeIsLeftAloneEvenOnAnOkList() {
        for (MusicEntryView broken : List.of(entry(null, CALM, null), entry("Calm", null, null),
            new MusicEntryView(false, null, null, null))) {
            assertThat(projector.music(views("ok", Map.of("entries/calm", broken))))
                .doesNotContainKeys("music_calm_name", "music_calm_item", "music_calm_play");
        }
    }

    @Test
    void theMusicServiceIsOnlineOnlyWhenItsLibrarySaysSo() {
        assertThat(projector.music(Map.of())).containsExactly(Map.entry("music_online", "0"));
        assertThat(projector.music(Map.of("library/home", new MusicHomeView(false, "stale"))))
            .containsExactly(Map.entry("music_online", "0"));
    }

    @Test
    void aWholeLayoutNamesThreeVariablesAnEntryAndThreeOfTheService() {
        DeckLayout layout = Layouts.music("calm", "dinner");

        assertThat(VariableNames.all(layout)).contains("music_online", "music_link", "music_sync_ts",
            "music_dinner_name", "music_dinner_item", "music_dinner_play").doesNotHaveDuplicates()
            .hasSize(layout.variableCount()).hasSize(8 + 3 + 6);
        assertThat(layout.resyncPeriod()).isEqualTo(Duration.ofSeconds(60));
    }
}
