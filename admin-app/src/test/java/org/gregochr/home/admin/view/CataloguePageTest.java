package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;

import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.MusicHealth;
import org.gregochr.home.admin.testing.Reads;
import org.junit.jupiter.api.Test;

/**
 * The Favourites and scenes page's model: what it lists, how it is grouped and ordered, and what it says when a read
 * fails.
 */
class CataloguePageTest {

    private static final String ART = "0f1e2d3c4b5a6978";
    private static final String STATE = "{\"resources\":{}}";

    private static CataloguePage page(DevicesReads reads) {
        return CataloguePage.of(reads);
    }

    private static CataloguePage pageOf(String sonosCatalogue, String hueState, String hueCatalogue) {
        return page(Reads.of(STATE, sonosCatalogue, hueState, hueCatalogue));
    }

    private static String favourite(String key, String name, String extra) {
        return "{\"key\":\"" + key + "\",\"name\":\"" + name + "\"" + extra + "}";
    }

    private static String scene(String key, String name, String group, String level) {
        return "{\"key\":\"" + key + "\",\"name\":\"" + name + "\",\"group\":\"" + group + "\"" + level + "}";
    }

    private static String favourites(String... entries) {
        return "{\"favourites\":[" + String.join(",", entries) + "]}";
    }

    private static String scenes(String... entries) {
        return "{\"rooms\":[{\"key\":\"lounge\",\"name\":\"Lounge\"}],"
            + "\"zones\":[{\"key\":\"bed_zone\",\"name\":\"Bed\"}],\"scenes\":[" + String.join(",", entries) + "]}";
    }

    @Test
    void aFavouriteShowsItsNameTypeKeyPlayabilityRequestAndArt() {
        CataloguePage page = pageOf(favourites(favourite("radio_one", "Radio One",
            ",\"type\":\"radio\",\"playable\":true,\"art\":\"" + ART + "\"")), STATE, "{}");

        assertThat(page.favourites()).containsExactly(new FavouriteRow("Radio One", "R", "radio_one", "Radio station",
            "Playable", "good", "POST /v1/rooms/{room}/favourites/radio_one", true,
            "art/sonos/favourites/radio_one?v=" + ART));
    }

    @Test
    void aFavouriteThatCannotBePlayedStillShowsItsRequestNextToThat() {
        CataloguePage page = pageOf(favourites(favourite("shortcut", "Shortcut", ",\"type\":\"other\","
            + "\"playable\":false")), STATE, "{}");

        FavouriteRow row = page.favourites().getFirst();
        assertThat(row.favPlayText()).isEqualTo("Can't be played");
        assertThat(row.favPlayTone()).isEqualTo("off");
        assertThat(row.favRequest()).isEqualTo("POST /v1/rooms/{room}/favourites/shortcut");
        assertThat(row.favType()).isEqualTo("Other");
        assertThat(row.favHasArt()).isFalse();
        assertThat(row.favArt()).isEmpty();
    }

    @Test
    void aFavouriteWhoseServiceSaidNothingAboutPlayingOrTypeIsUnknown() {
        CataloguePage page = pageOf(favourites(favourite("mystery", "Mystery", "")), STATE, "{}");

        FavouriteRow row = page.favourites().getFirst();
        assertThat(row.favPlayText()).isEqualTo("Unknown");
        assertThat(row.favPlayTone()).isEqualTo("warn");
        assertThat(row.favType()).isEqualTo("Unknown");
    }

    @Test
    void everyTypeTheServiceSendsIsInWordsAndAnotherIsShownAsGiven() {
        CataloguePage page = pageOf(favourites(favourite("a", "A", ",\"type\":\"radio\""),
            favourite("b", "B", ",\"type\":\"playlist\""), favourite("c", "C", ",\"type\":\"album\""),
            favourite("d", "D", ",\"type\":\"artist\""), favourite("e", "E", ",\"type\":\"track\""),
            favourite("f", "F", ",\"type\":\"container\""), favourite("g", "G", ",\"type\":\"other\""),
            favourite("h", "H", ",\"type\":\"podcast\"")), STATE, "{}");

        assertThat(page.favourites()).extracting(FavouriteRow::favType).containsExactly("Radio station", "Playlist",
            "Album", "Artist", "Track", "Container", "Other", "podcast");
    }

    @Test
    void aFavouriteWithNoNameIsShownByItsKeyAndAnArtIdThatIsNotWellFormedIsNoArt() {
        CataloguePage page = pageOf(favourites(favourite("nameless", "", ",\"art\":\"NOT-AN-ID\"")), STATE, "{}");

        FavouriteRow row = page.favourites().getFirst();
        assertThat(row.favName()).isEqualTo("nameless");
        assertThat(row.favLetter()).isEqualTo("N");
        assertThat(row.favHasArt()).isFalse();
    }

    @Test
    void favouritesAreByNameIgnoringCaseThenByKey() {
        CataloguePage page = pageOf(favourites(favourite("zed", "beta", ""), favourite("b_two", "Alpha", ""),
            favourite("b_one", "alpha", ""), favourite("a_one", "Beta", "")), STATE, "{}");

        assertThat(page.favourites()).extracting(FavouriteRow::favKey).containsExactly("b_one", "b_two", "a_one",
            "zed");
    }

    @Test
    void anEntryOfAnotherKindInTheSonosCatalogueIsNotAFavourite() {
        CataloguePage page = pageOf("{\"rooms\":[{\"key\":\"lounge\",\"name\":\"Lounge\"}]}", STATE, "{}");

        assertThat(page.favourites()).isEmpty();
    }

    @Test
    void scenesAreGroupedByTheirRoomOrZoneWithTheGroupsNameAndKind() {
        CataloguePage page = pageOf("{}", STATE, scenes(
            scene("lounge_relax", "Relax", "rooms/lounge", ",\"level\":35.5"),
            scene("bed_zone_read", "Read", "zones/bed_zone", ""),
            scene("lounge_bright", "Bright", "rooms/lounge", ",\"level\":100")));

        assertThat(page.sceneGroups()).extracting(SceneGroup::groupName, SceneGroup::groupKind,
            SceneGroup::groupHasKind).containsExactly(tuple("Bed", "zone", true),
            tuple("Lounge", "room", true));
        SceneGroup lounge = page.sceneGroups().get(1);
        assertThat(lounge.groupScenes()).containsExactly(
            new SceneRow("Bright", "lounge_bright", true, "100 %", false, "POST /v1/scenes/lounge_bright/recall"),
            new SceneRow("Relax", "lounge_relax", true, "36 %", false, "POST /v1/scenes/lounge_relax/recall"));
    }

    @Test
    void aSceneWithNoLevelHasNone() {
        CataloguePage page = pageOf("{}", STATE, scenes(scene("bed_zone_read", "Read", "zones/bed_zone", "")));

        SceneRow row = page.sceneGroups().getFirst().groupScenes().getFirst();
        assertThat(row.sceneHasLevel()).isFalse();
        assertThat(row.sceneLevel()).isEmpty();
    }

    @Test
    void theActiveSceneIsTheOneItsGroupsStateNamesAndNoOtherInTheGroupOrElsewhere() {
        String hueState = "{\"resources\":{\"rooms/lounge\":{\"reported\":{\"activeScene\":\"lounge_relax\"}},"
            + "\"zones/bed_zone\":{\"reported\":{\"activeScene\":\"lounge_relax\"}}}}";
        CataloguePage page = pageOf("{}", hueState, scenes(scene("lounge_relax", "Relax", "rooms/lounge", ""),
            scene("lounge_bright", "Bright", "rooms/lounge", ""), scene("bed_zone_read", "Read", "zones/bed_zone", ""),
            scene("lounge_relax", "Relax", "zones/bed_zone", "")));

        assertThat(page.sceneGroups().stream().flatMap(group -> group.groupScenes().stream()
            .filter(SceneRow::sceneActive).map(row -> group.groupName() + ":" + row.sceneKey())).toList())
            .containsExactly("Bed:lounge_relax", "Lounge:lounge_relax");
    }

    @Test
    void aSceneIsNotActiveWhenItsGroupIsNotInTheStateOrReportsNone() {
        String hueState = "{\"resources\":{\"rooms/lounge\":{\"reported\":{\"activeScene\":null}}}}";
        CataloguePage page = pageOf("{}", hueState, scenes(scene("lounge_relax", "Relax", "rooms/lounge", ""),
            scene("bed_zone_read", "Read", "zones/bed_zone", "")));

        assertThat(page.sceneGroups()).flatExtracting(SceneGroup::groupScenes).extracting(SceneRow::sceneActive)
            .containsOnly(false);
    }

    @Test
    void aSceneWhoseGroupIsNotOneOfTheTwoKindsOrHasNoValidKeyIsUnderNoRoomOrZoneLast() {
        CataloguePage page = pageOf("{}", STATE, scenes(scene("a_scene", "A", "", ""),
            scene("b_scene", "B", "lights/lounge", ""), scene("c_scene", "C", "rooms/Lounge", ""),
            scene("d_scene", "D", "rooms", ""), scene("e_scene", "E", "rooms/lounge", "")));

        assertThat(page.sceneGroups()).extracting(SceneGroup::groupName).containsExactly("Lounge",
            "No room or zone");
        SceneGroup none = page.sceneGroups().get(1);
        assertThat(none.groupKind()).isEmpty();
        assertThat(none.groupHasKind()).isFalse();
        assertThat(none.groupScenes()).extracting(SceneRow::sceneKey).containsExactly("a_scene", "b_scene", "c_scene",
            "d_scene");
    }

    @Test
    void aGroupWithNoNameInTheCatalogueIsNamedByItsKeyAndGroupsAreByName() {
        CataloguePage page = pageOf("{}", STATE, "{\"rooms\":[{\"key\":\"b\",\"name\":\"alpha\"}],\"scenes\":["
            + scene("a_scene", "A", "rooms/a", "") + "," + scene("b_scene", "B", "zones/z", "") + ","
            + scene("c_scene", "C", "rooms/b", "") + "]}");

        assertThat(page.sceneGroups()).extracting(SceneGroup::groupName).containsExactly("a", "alpha", "z");
    }

    @Test
    void aRoomAndAZoneOfOneNameAreInAFixedOrderWhateverTheCatalogueOrderIs() {
        String body = "{\"rooms\":[{\"key\":\"den\",\"name\":\"Den\"}],\"zones\":[{\"key\":\"den\","
            + "\"name\":\"Den\"}],\"scenes\":[" + scene("z_scene", "Z", "zones/den", "") + ","
            + scene("r_scene", "R", "rooms/den", "") + "]}";

        CataloguePage page = pageOf("{}", STATE, body);

        assertThat(page.sceneGroups()).extracting(SceneGroup::groupKind).containsExactly("room", "zone");
    }

    @Test
    void theGroupWithNoRoomOrZoneIsLastEvenWhenItsNameWouldSortEarlier() {
        String body = "{\"rooms\":[{\"key\":\"zed\",\"name\":\"Zed\"}],\"scenes\":["
            + scene("a_scene", "A", "", "") + "," + scene("z_scene", "Z", "rooms/zed", "") + "]}";

        CataloguePage page = pageOf("{}", STATE, body);

        assertThat(page.sceneGroups()).extracting(SceneGroup::groupName).containsExactly("Zed", "No room or zone");
    }

    @Test
    void groupsAreByNameIgnoringCaseAndThenByTheCaseOfTheName() {
        String body = "{\"rooms\":[{\"key\":\"b\",\"name\":\"Beta\"},{\"key\":\"a\",\"name\":\"alpha\"},"
            + "{\"key\":\"den\",\"name\":\"den\"}],\"zones\":[{\"key\":\"den\",\"name\":\"Den\"}],"
            + "\"scenes\":[" + scene("b_s", "B", "rooms/b", "") + "," + scene("a_s", "A", "rooms/a", "") + ","
            + scene("r_s", "R", "rooms/den", "") + "," + scene("z_s", "Z", "zones/den", "") + "]}";

        CataloguePage page = pageOf("{}", STATE, body);

        assertThat(page.sceneGroups()).extracting(SceneGroup::groupName).containsExactly("alpha", "Beta", "Den",
            "den");
    }

    @Test
    void scenesAreByNameThenKeyAndASceneWithNoNameIsShownByItsKey() {
        CataloguePage page = pageOf("{}", STATE, scenes(scene("lounge_z", "Same", "rooms/lounge", ""),
            scene("lounge_a", "same", "rooms/lounge", ""), scene("lounge_b", "", "rooms/lounge", "")));

        assertThat(page.sceneGroups().getFirst().groupScenes()).extracting(SceneRow::sceneName,
            SceneRow::sceneKey).containsExactly(tuple("lounge_b", "lounge_b"),
            tuple("same", "lounge_a"),
            tuple("Same", "lounge_z"));
    }

    @Test
    void anEntryOfAnotherKindInTheHueCatalogueIsNotAScene() {
        CataloguePage page = pageOf("{}", STATE, "{\"rooms\":[{\"key\":\"lounge\",\"name\":\"Lounge\"}]}");

        assertThat(page.sceneGroups()).isEmpty();
    }

    @Test
    void aFailedCatalogueReadIsABannerAndNothingIsListed() {
        DevicesReads well = Reads.allWell();
        DevicesReads reads = new DevicesReads(well.sonosState(), Reads.missing("timeout"), well.hueState(),
            Reads.missing("status 503"), true, well.deck(), MusicHealth.NONE);

        CataloguePage page = page(reads);

        assertThat(page.banners()).extracting(Banner::bannerText).containsExactly(
            "Sonos catalogue could not be read (timeout).", "Hue catalogue could not be read (status 503).");
        assertThat(page.favourites()).isEmpty();
        assertThat(page.sceneGroups()).isEmpty();
    }

    @Test
    void aFailedHueStateReadIsABannerThatSaysNoSceneIsShownActive() {
        DevicesReads well = Reads.allWell();
        DevicesReads reads = new DevicesReads(well.sonosState(), well.sonosCatalogue(), Reads.missing("unreachable"),
            well.hueCatalogue(), true, well.deck(), MusicHealth.NONE);

        CataloguePage page = page(reads);

        assertThat(page.banners()).extracting(Banner::bannerText).containsExactly(
            "Hue state could not be read (unreachable). The active scene is not shown.");
        assertThat(page.sceneGroups()).flatExtracting(SceneGroup::groupScenes).isNotEmpty()
            .extracting(SceneRow::sceneActive).containsOnly(false);
    }

    @Test
    void theFrameMarksThePageCurrentNeverRefreshesItselfAndCarriesTheDots() {
        CataloguePage page = CataloguePage.of(Reads.allWell());

        assertThat(page.frame().frameTitle()).isEqualTo("Favourites and scenes");
        assertThat(page.frame().frameNav()).filteredOn(Frame.Nav::navCurrent).extracting(Frame.Nav::navPath)
            .containsExactly("catalogue");
        assertThat(page.frame().frameRefreshes()).as("a request being copied must never be lost").isFalse();
        assertThat(page.frame().frameDots()).extracting(Dot::dotName).containsExactly("Sonos", "Hue", "Deck");
    }

    @Test
    void theRealPlaceholderCataloguesGiveTheFavouriteAndTheActiveScene() {
        CataloguePage page = CataloguePage.of(Reads.allWell());

        assertThat(page.favourites()).extracting(FavouriteRow::favName).containsExactly("Radio One");
        assertThat(page.favourites().getFirst().favArt()).isEqualTo("art/sonos/favourites/radio_one?v=" + ART);
        assertThat(page.sceneGroups()).hasSize(1);
        assertThat(page.sceneGroups().getFirst().groupScenes()).extracting(SceneRow::sceneActive)
            .containsExactly(true);
    }

    @Test
    void theModelHasEachPartUnderTheNameTheTemplateUses() {
        CataloguePage page = CataloguePage.of(Reads.allWell());

        assertThat(page.model()).containsOnlyKeys("frame", "banners", "favourites", "sceneGroups");
        assertThat(page.model().get("favourites")).isEqualTo(page.favourites());
        assertThat(page.model().get("sceneGroups")).isEqualTo(page.sceneGroups());
        assertThat(page.model().get("banners")).isEqualTo(List.<Banner>of());
        assertThat(page.model().get("frame")).isSameAs(page.frame());
    }
}
