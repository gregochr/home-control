package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.MusicHealth;
import org.gregochr.home.admin.testing.Reads;
import org.gregochr.home.admin.testing.SpringYaml;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class DiscoveryPageTest {

    private static final String NO_STATE = "{\"resources\":{}}";
    private static final String EMPTY = "{}";
    private static final String LOUNGE_ID = "0123456789abcdef";
    private static final String BED_ID = "fedcba9876543210";
    private static final String RADIO_ID = "00112233445566ff";
    private static final String OTHER_ID = "ffeeddccbbaa9988";

    private static DevicesReads reads(String sonosCatalogue, String hueCatalogue) {
        return Reads.of(NO_STATE, sonosCatalogue, NO_STATE, hueCatalogue);
    }

    private static DiscoveryPage sonos(String catalogue) {
        return DiscoveryPage.of(reads(catalogue, EMPTY));
    }

    private static DiscoverySection section(DiscoveryPage page, String id) {
        return page.sections().stream().filter(section -> section.sectionId().equals(id)).findFirst().orElseThrow();
    }

    private static DiscoveryRow row(DiscoverySection section, String key) {
        return section.sectionRows().stream().filter(row -> row.rowKey().equals(key)).findFirst().orElseThrow();
    }

    /** What Spring binds the block's {@code pins:} to. */
    private static Map<String, Map<String, String>> bound(String block) {
        return SpringYaml.pins(block, "pins");
    }

    @Test
    void aPinnedKeyIsPinnedWithItsLineToCopy() {
        DiscoveryRow row = row(section(sonos("{\"rooms\":[{\"key\":\"lounge\",\"id\":\"" + LOUNGE_ID
            + "\",\"name\":\"Lounge\",\"pinned\":true}]}"), "sonos-discovery"), "lounge");

        assertThat(row).isEqualTo(new DiscoveryRow("rooms", "Lounge", "lounge", LOUNGE_ID, "Pinned", "good",
            "Held by a pin on its id, so a rename keeps it.", "", true, false, "sonos.pins.rooms",
            "\"lounge\": \"0123456789abcdef\"", true));
    }

    @Test
    void aDerivedKeyIsDerivedWithItsLineToCopy() {
        DiscoveryRow row = row(section(sonos("{\"favourites\":[{\"key\":\"radio_one\",\"id\":\"" + RADIO_ID
            + "\",\"name\":\"Radio One\",\"pinned\":false}]}"), "sonos-discovery"), "radio_one");

        assertThat(row).isEqualTo(new DiscoveryRow("favourites", "Radio One", "radio_one", RADIO_ID, "Derived", "off",
            "Made from its name, so a rename changes it.", "", true, false, "sonos.pins.favourites",
            "\"radio_one\": \"00112233445566ff\"", true));
    }

    @Test
    void aKeyWhoseServiceDoesNotSayIsUnknownAndStillHasItsLine() {
        DiscoveryRow row = row(section(sonos("{\"rooms\":[{\"key\":\"lounge\",\"id\":\"" + LOUNGE_ID
            + "\",\"name\":\"Lounge\"}]}"), "sonos-discovery"), "lounge");

        assertThat(row.rowHow()).isEqualTo("Unknown");
        assertThat(row.rowTone()).isEqualTo("warn");
        assertThat(row.rowWhy()).isEqualTo("The service did not say how this key is held.");
        assertThat(row.rowYaml()).isEqualTo("\"lounge\": \"0123456789abcdef\"");
    }

    @Test
    void anEntryWithNoNameOrNoIdSaysSoAndOffersNoLine() {
        DiscoveryRow row = row(section(sonos("{\"rooms\":[{\"key\":\"lounge\",\"pinned\":true}]}"),
            "sonos-discovery"), "lounge");

        assertThat(row.rowName()).isEqualTo("-");
        assertThat(row.rowId()).isEqualTo("none");
        assertThat(row.rowHasYaml()).isFalse();
        assertThat(row.rowYaml()).isEmpty();
        assertThat(row.rowYamlPath()).isEmpty();
    }

    private static Stream<Arguments> knownReasons() {
        return Stream.of(
            Arguments.of("collision", "Two devices make the same key from their names, so neither has one.",
                "Pin each of them to a key of your own."),
            Arguments.of("no-key", "Its name makes no usable key.", "Pin it to a key of your own."),
            Arguments.of("no-group", "The room or zone this scene belongs to has no key, so the scene cannot be "
                + "keyed.", "Give the room or zone a key first (pin it); the scene's key then follows, or pin the "
                + "scene itself."),
            Arguments.of("no-room", "The room this setting names is not among the rooms found.",
                "Correct the key in the configuration, or remove the setting."),
            Arguments.of("pin-unmatched", "No device has the id this pin names.",
                "Check the id against the catalogue, or remove the pin."));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("knownReasons")
    void everyKnownReasonIsInWordsWithItsFix(String reason, String why, String fix) {
        String catalogue = "{\"unresolved\":[{\"kind\":\"scenes\",\"id\":\"" + LOUNGE_ID + "\",\"reason\":\""
            + reason + "\",\"key\":\"movie\"}]}";
        DiscoverySection section = section(DiscoveryPage.of(reads(EMPTY, catalogue)), "hue-discovery");

        DiscoveryRow row = section.sectionRows().getFirst();

        assertThat(row.rowHow()).isEqualTo("Unresolved");
        assertThat(row.rowTone()).isEqualTo("bad");
        assertThat(row.rowWhy()).isEqualTo(why);
        assertThat(row.rowFix()).isEqualTo(fix);
        assertThat(row.rowHasWhy()).isTrue();
        assertThat(row.rowHasFix()).isTrue();
    }

    @Test
    void aReasonThisAppDoesNotKnowIsUnresolvedWithNoFix() {
        DiscoverySection section = section(DiscoveryPage.of(reads("{\"unresolved\":[{\"kind\":\"rooms\",\"id\":\""
            + LOUNGE_ID + "\",\"reason\":\"brand-new-reason\"}]}", EMPTY)), "sonos-discovery");

        DiscoveryRow row = section.sectionRows().getFirst();

        assertThat(row.rowHow()).isEqualTo("Unresolved");
        assertThat(row.rowWhy()).isEmpty();
        assertThat(row.rowFix()).isEmpty();
        assertThat(row.rowHasWhy()).isFalse();
        assertThat(row.rowHasFix()).isFalse();
        assertThat(row.rowYaml()).as("nothing to copy for a reason not known").isEmpty();
        assertThat(section.sectionRows()).extracting(DiscoveryRow::rowWhy).doesNotContain("brand-new-reason");
    }

    @Test
    void anUnresolvedRowHasNoNameAndNoneForWhatIsMissing() {
        DiscoveryRow row = section(sonos("{\"unresolved\":[{\"kind\":\"max-volume-per-room\",\"reason\":\"no-room\","
            + "\"key\":\"attic\"},{\"kind\":\"default-coordinator\",\"reason\":\"no-room\"}]}"),
            "sonos-discovery").sectionRows().get(1);

        assertThat(row.rowKind()).isEqualTo("default-coordinator");
        assertThat(row.rowName()).isEqualTo("-");
        assertThat(row.rowKey()).isEqualTo("none");
        assertThat(row.rowId()).isEqualTo("none");
    }

    @Test
    void aCollisionAndANoKeyEntryGetAChooseALineAndNothingElseDoes() {
        DiscoverySection section = section(DiscoveryPage.of(reads(EMPTY, "{\"unresolved\":["
            + "{\"kind\":\"zones\",\"id\":\"" + LOUNGE_ID + "\",\"reason\":\"collision\"},"
            + "{\"kind\":\"lights\",\"id\":\"" + BED_ID + "\",\"reason\":\"no-key\"},"
            + "{\"kind\":\"scenes\",\"id\":\"" + RADIO_ID + "\",\"reason\":\"no-group\"},"
            + "{\"kind\":\"lights\",\"id\":\"" + OTHER_ID + "\",\"reason\":\"pin-unmatched\",\"key\":\"lamp\"}]}")),
            "hue-discovery");

        assertThat(section.sectionRows()).extracting(DiscoveryRow::rowYaml).containsExactly(
            "# choose_a_key: \"0123456789abcdef\"", "# choose_a_key: \"fedcba9876543210\"", "", "");
        assertThat(section.sectionRows()).extracting(DiscoveryRow::rowYamlPath).containsExactly("hue.pins.zones",
            "hue.pins.lights", "", "");
        assertThat(section.sectionRows()).extracting(DiscoveryRow::rowHasYaml).containsExactly(true, true, false,
            false);
        assertThat(section.sectionRows().get(3).rowKey()).isEqualTo("lamp");
    }

    @Test
    void aCollisionOfAKindThisServiceDoesNotKeyGetsNoLine() {
        DiscoverySection section = section(sonos("{\"unresolved\":[{\"kind\":\"household\",\"id\":\"" + LOUNGE_ID
            + "\",\"reason\":\"collision\"},{\"kind\":\"scenes\",\"id\":\"" + BED_ID + "\",\"reason\":\"no-key\"}]}"),
            "sonos-discovery");

        assertThat(section.sectionRows()).extracting(DiscoveryRow::rowHasYaml).containsExactly(false, false);
        assertThat(section.sectionYaml()).doesNotContain("choose_a_key");
    }

    @Test
    void theBlockCommentsOnlyWhatNeedsAKeyUnderItsOwnKind() {
        DiscoverySection section = section(DiscoveryPage.of(reads(EMPTY, "{\"unresolved\":["
            + "{\"kind\":\"rooms\",\"id\":\"" + LOUNGE_ID + "\",\"reason\":\"collision\"},"
            + "{\"kind\":\"zones\",\"id\":\"" + OTHER_ID + "\",\"reason\":\"pin-unmatched\",\"key\":\"gone\"},"
            + "{\"kind\":\"scenes\",\"id\":\"" + RADIO_ID + "\",\"reason\":\"no-group\"},"
            + "{\"kind\":\"lights\",\"id\":\"" + BED_ID + "\",\"reason\":\"no-key\"}]}")), "hue-discovery");

        assertThat(section.sectionHasRows()).isTrue();
        assertThat(section.sectionYaml()).isEqualTo("""
              pins:
                rooms:
                  # choose_a_key: "0123456789abcdef"
                zones:
                  "gone": "ffeeddccbbaa9988"  # matched nothing when this page was read
                scenes:
                lights:
                  # choose_a_key: "fedcba9876543210"
            """);
    }

    @Test
    void withTheBridgeOfflineEveryPinThatMatchesNothingIsStillInTheBlock() {
        DiscoverySection section = section(DiscoveryPage.of(reads(EMPTY, "{\"unresolved\":["
            + "{\"kind\":\"rooms\",\"id\":\"" + LOUNGE_ID + "\",\"reason\":\"pin-unmatched\",\"key\":\"lounge\"},"
            + "{\"kind\":\"rooms\",\"id\":\"" + BED_ID + "\",\"reason\":\"pin-unmatched\",\"key\":\"on\"},"
            + "{\"kind\":\"zones\",\"id\":\"" + RADIO_ID + "\",\"reason\":\"pin-unmatched\",\"key\":\"guest\"},"
            + "{\"kind\":\"lights\",\"id\":\"" + OTHER_ID + "\",\"reason\":\"pin-unmatched\",\"key\":\"lamp\"}]}")),
            "hue-discovery");

        assertThat(section.sectionHasYamlNote()).isFalse();
        assertThat(bound(section.sectionYaml())).isEqualTo(Map.of(
            "rooms", Map.of("lounge", LOUNGE_ID, "on", BED_ID), "zones", Map.of("guest", RADIO_ID),
            "scenes", Map.of(), "lights", Map.of("lamp", OTHER_ID)));
        assertThat(section.sectionYaml()).contains("\"on\": \"fedcba9876543210\"  # matched nothing");
    }

    @Test
    void anUnmatchedPinThatClashesWithAKeyInTheCatalogueIsACommentNotASecondKey() {
        DiscoverySection section = section(sonos("{\"rooms\":[{\"key\":\"lounge\",\"id\":\"" + LOUNGE_ID
            + "\",\"pinned\":true}],\"unresolved\":[{\"kind\":\"rooms\",\"id\":\"" + BED_ID
            + "\",\"reason\":\"pin-unmatched\",\"key\":\"lounge\"}]}"), "sonos-discovery");

        assertThat(section.sectionYaml()).contains("# \"lounge\": \"" + BED_ID + "\"  # not kept");
        assertThat(bound(section.sectionYaml()).get("rooms")).isEqualTo(Map.of("lounge", LOUNGE_ID));
    }

    @Test
    void anUnmatchedPinWithoutAUsableKeyCannotBeKeptAndIsCounted() {
        DiscoverySection section = section(sonos("{\"unresolved\":[{\"kind\":\"rooms\",\"id\":\"" + BED_ID
            + "\",\"reason\":\"pin-unmatched\"}]}"), "sonos-discovery");

        assertThat(section.sectionHasYamlNote()).isTrue();
        assertThat(section.sectionYamlNote()).startsWith("1 entry was left out of this block");
    }

    @Test
    void theWholeBlockPinsEveryResolvedKeyAndCommentsWhatHasNone() {
        DiscoverySection section = section(DiscoveryPage.of(reads(EMPTY, """
            {"rooms":[{"key":"lounge","id":"0123456789abcdef","name":"Lounge","pinned":true}],
             "zones":[{"key":"bed_zone","id":"fedcba9876543210","name":"Bed zone","pinned":false}],
             "scenes":[{"key":"lounge_relax","id":"00112233445566ff","name":"Relax"}],
             "lights":[],
             "unresolved":[{"kind":"lights","id":"ffeeddccbbaa9988","reason":"no-key"}]}
            """)), "hue-discovery");

        assertThat(section.sectionYaml()).isEqualTo("""
              pins:
                rooms:
                  "lounge": "0123456789abcdef"  # Lounge
                zones:
                  "bed_zone": "fedcba9876543210"  # Bed zone
                scenes:
                  "lounge_relax": "00112233445566ff"  # Relax
                lights:
                  # choose_a_key: "ffeeddccbbaa9988"
            """);
        assertThat(bound(section.sectionYaml())).isEqualTo(Map.of(
            "rooms", Map.of("lounge", LOUNGE_ID), "zones", Map.of("bed_zone", BED_ID),
            "scenes", Map.of("lounge_relax", RADIO_ID), "lights", Map.of()));
        assertThat(section.sectionHasYamlNote()).isFalse();
        assertThat(section.sectionYamlNote()).isEmpty();
        assertThat(section.sectionConfigPath()).isEqualTo("hue");
    }

    @Test
    void theSonosBlockHasRoomsAndFavouritesOnly() {
        DiscoverySection section = section(sonos("{\"rooms\":[{\"key\":\"lounge\",\"id\":\"" + LOUNGE_ID
            + "\",\"pinned\":false}],\"favourites\":[{\"key\":\"radio_one\",\"id\":\"" + RADIO_ID
            + "\",\"pinned\":true}],\"zones\":[{\"key\":\"z\",\"id\":\"" + BED_ID + "\"}]}"), "sonos-discovery");

        assertThat(bound(section.sectionYaml())).isEqualTo(Map.of("rooms", Map.of("lounge", LOUNGE_ID),
            "favourites", Map.of("radio_one", RADIO_ID)));
        assertThat(section.sectionConfigPath()).isEqualTo("sonos");
    }

    @Test
    void anEntryThatCannotBeWrittenIsLeftOutOfTheBlockAndTheNoteSaysHowMany() {
        DiscoverySection one = section(sonos("{\"rooms\":[{\"key\":\"lounge\",\"id\":\"" + LOUNGE_ID
            + "\"},{\"key\":\"bed1\"}]}"), "sonos-discovery");
        DiscoverySection two = section(sonos("{\"rooms\":[{\"key\":\"a\"},{\"key\":\"b\"}]}"), "sonos-discovery");

        assertThat(one.sectionHasYamlNote()).isTrue();
        assertThat(one.sectionYamlNote()).isEqualTo("1 entry was left out of this block: a key or an id the service "
            + "gave is not one a pin can use. Any pin you already have for it is not in this block: keep it by hand.");
        assertThat(one.sectionYaml()).doesNotContain("bed1");
        assertThat(two.sectionYamlNote()).startsWith("2 entries were left out of this block");
        assertThat(two.sectionYamlNote()).endsWith("Any pin you already have for them is not in this block: keep it "
            + "by hand.");
    }

    @Test
    void severalHouseholdsEachGetTheirLineAndTheFollowedOneIsSaid() {
        DiscoverySection section = section(sonos("""
            {"households":[{"id":"00112233445566ff","players":3,"chosen":true},{"id":"ffeeddccbbaa9988"}]}
            """), "sonos-discovery");

        assertThat(section.sectionHasHouseholds()).isTrue();
        assertThat(section.sectionHouseholds()).containsExactly(
            new HouseholdLine("00112233445566ff, players: 3, followed now", "household: \"00112233445566ff\""),
            new HouseholdLine("ffeeddccbbaa9988", "household: \"ffeeddccbbaa9988\""));
    }

    @Test
    void oneHouseholdOrNoneIsNotAChoice() {
        assertThat(section(sonos("{\"households\":[{\"id\":\"" + RADIO_ID + "\",\"chosen\":true}]}"),
            "sonos-discovery").sectionHasHouseholds()).isFalse();
        assertThat(section(sonos(EMPTY), "sonos-discovery").sectionHasHouseholds()).isFalse();
        assertThat(section(sonos(EMPTY), "sonos-discovery").sectionHouseholds()).isEmpty();
    }

    @Test
    void theTableAndTheCountsComeFromOneCatalogueEachAcrossBothServices() {
        DiscoveryPage page = DiscoveryPage.of(Reads.allWell());

        assertThat(page.sections()).extracting(DiscoverySection::sectionId).containsExactly("sonos-discovery",
            "hue-discovery");
        assertThat(page.sections()).extracting(DiscoverySection::sectionTitle).containsExactly("Sonos", "Hue");
        assertThat(page.sections().get(0).sectionRows()).extracting(DiscoveryRow::rowHow)
            .containsExactly("Derived", "Pinned", "Pinned");
        assertThat(page.sections().get(1).sectionRows()).extracting(DiscoveryRow::rowHow)
            .containsExactly("Derived", "Pinned", "Derived", "Derived");
        assertThat(page.stats()).containsExactly(new Stat("Pinned", "3"), new Stat("Derived", "4"),
            new Stat("Unresolved", "0"));
        assertThat(page.banners()).isEmpty();
    }

    @Test
    void unresolvedEntriesAreCountedAndListedAfterTheKeyedOnesOfTheirService() {
        DiscoveryPage page = DiscoveryPage.of(reads(
            "{\"rooms\":[{\"key\":\"lounge\",\"pinned\":true}],\"unresolved\":[{\"kind\":\"rooms\",\"reason\":\"x\"}]}",
            "{\"zones\":[{\"key\":\"z\",\"pinned\":false}],\"unresolved\":[{\"kind\":\"lights\",\"reason\":\"x\"},"
                + "{\"kind\":\"lights\",\"reason\":\"y\"}]}"));

        assertThat(page.stats()).containsExactly(new Stat("Pinned", "1"), new Stat("Derived", "1"),
            new Stat("Unresolved", "3"));
        assertThat(page.sections().get(0).sectionRows()).extracting(DiscoveryRow::rowHow)
            .containsExactly("Pinned", "Unresolved");
        assertThat(page.sections().get(1).sectionRows()).extracting(DiscoveryRow::rowHow)
            .containsExactly("Derived", "Unresolved", "Unresolved");
    }

    @Test
    void anUnknownHowIsInNoCount() {
        DiscoveryPage page = sonos("{\"rooms\":[{\"key\":\"a\"},{\"key\":\"b\",\"pinned\":true}]}");

        assertThat(page.stats()).containsExactly(new Stat("Pinned", "1"), new Stat("Derived", "0"),
            new Stat("Unresolved", "0"));
    }

    @Test
    void oneServiceThatCouldNotBeReadIsABannerAndTheOtherStillShows() {
        DevicesReads well = Reads.allWell();
        DiscoveryPage page = DiscoveryPage.of(new DevicesReads(well.sonosState(), Reads.missing("timeout"),
            well.hueState(), well.hueCatalogue(), true, well.deck(), MusicHealth.NONE));

        assertThat(page.banners()).containsExactly(new Banner("Sonos catalogue could not be read (timeout)."));
        assertThat(page.sections()).extracting(DiscoverySection::sectionId).containsExactly("hue-discovery");
        assertThat(page.stats()).containsExactly(new Stat("Pinned", "1"), new Stat("Derived", "3"),
            new Stat("Unresolved", "0"));
    }

    @Test
    void hueNotYetReadIsABannerWithItsStatus() {
        DevicesReads well = Reads.allWell();
        DiscoveryPage page = DiscoveryPage.of(new DevicesReads(well.sonosState(), well.sonosCatalogue(),
            well.hueState(), Reads.missing("status 503"), true, well.deck(), MusicHealth.NONE));

        assertThat(page.banners()).containsExactly(new Banner("Hue catalogue could not be read (status 503)."));
        assertThat(page.sections()).extracting(DiscoverySection::sectionId).containsExactly("sonos-discovery");
    }

    @Test
    void whenNeitherCatalogueCanBeReadThereAreTwoBannersNoSectionsAndNoCounts() {
        DevicesReads well = Reads.allWell();
        DiscoveryPage page = DiscoveryPage.of(new DevicesReads(well.sonosState(), Reads.missing("unreachable"),
            well.hueState(), Reads.missing("bad-json"), true, well.deck(), MusicHealth.NONE));

        assertThat(page.banners()).extracting(Banner::bannerText).containsExactly(
            "Sonos catalogue could not be read (unreachable).", "Hue catalogue could not be read (bad-json).");
        assertThat(page.sections()).isEmpty();
        assertThat(page.stats()).containsExactly(new Stat("Pinned", "-"), new Stat("Derived", "-"),
            new Stat("Unresolved", "-"));
    }

    @Test
    void unresolvedComesFromTheCatalogueEvenWhenTheStatusResourceDisagrees() {
        String sonosState = "{\"resources\":{\"household/home\":{\"reported\":{\"online\":true,"
            + "\"unresolved\":[\"rooms/from_state\"]}}}}";
        String sonosCatalogue = "{\"unresolved\":[{\"kind\":\"rooms\",\"id\":\"" + LOUNGE_ID
            + "\",\"reason\":\"collision\"}]}";
        String hueState = "{\"resources\":{\"bridge/home\":{\"reported\":{\"online\":true,"
            + "\"unresolved\":[\"scenes/a\",\"scenes/b\",\"scenes/c\"]}}}}";

        DiscoveryPage page = DiscoveryPage.of(Reads.of(sonosState, sonosCatalogue, hueState, EMPTY));

        assertThat(page.sections().get(0).sectionRows()).hasSize(1);
        assertThat(page.sections().get(0).sectionRows().getFirst().rowId()).isEqualTo(LOUNGE_ID);
        assertThat(page.sections().get(1).sectionRows()).isEmpty();
        assertThat(page.stats().get(2)).isEqualTo(new Stat("Unresolved", "1"));
    }

    @Test
    void aCatalogueThatNamesNothingHasNoRows() {
        DiscoverySection section = section(sonos(EMPTY), "sonos-discovery");

        assertThat(section.sectionHasRows()).isFalse();
        assertThat(section.sectionRows()).isEmpty();
        assertThat(bound(section.sectionYaml())).isEqualTo(Map.of("rooms", Map.of(), "favourites", Map.of()));
    }

    @Test
    void theFrameHasNoRefreshTheTitleAndDiscoveryCurrent() {
        Frame frame = DiscoveryPage.of(Reads.allWell()).frame();

        assertThat(frame.frameRefreshes()).isFalse();
        assertThat(frame.frameRefreshSeconds()).isZero();
        assertThat(frame.frameTitle()).isEqualTo("Discovery");
        assertThat(frame.frameNav()).containsExactly(new Frame.Nav("Devices", "", false),
            new Frame.Nav("Favourites and scenes", "catalogue", false),
            new Frame.Nav("Music", "music", false),
            new Frame.Nav("Commands", "commands", false), new Frame.Nav("Discovery", "discovery", true));
        assertThat(frame.frameDots()).extracting(Dot::dotName).containsExactly("Sonos", "Hue", "Deck");
    }

    @Test
    void theModelNamesEachPartForTheTemplate() {
        DiscoveryPage page = DiscoveryPage.of(Reads.allWell());

        Map<String, Object> model = page.model();

        assertThat(model).containsOnlyKeys("frame", "banners", "stats", "services");
        assertThat(model.get("frame")).isSameAs(page.frame());
        assertThat(model.get("banners")).isEqualTo(page.banners());
        assertThat(model.get("stats")).isEqualTo(page.stats());
        assertThat(model.get("services")).isEqualTo(page.sections());
    }

    @Test
    void thePageCopiesItsListsAndRefusesNulls() {
        DiscoveryPage page = DiscoveryPage.of(Reads.allWell());
        List<Banner> banners = new java.util.ArrayList<>();
        DiscoveryPage copy = new DiscoveryPage(page.frame(), banners, page.stats(), page.sections());
        banners.add(new Banner("later"));

        assertThat(copy.banners()).isEmpty();
        assertThatThrownBy(() -> new DiscoveryPage(null, List.of(), List.of(), List.of()))
            .isInstanceOf(NullPointerException.class);
    }

    @Test
    void everyKnownReasonHasWordsAndAFixAndAnUnknownOneNeither() {
        for (String reason : List.of("collision", "no-key", "no-group", "no-room", "pin-unmatched")) {
            assertThat(Reasons.of("rooms", reason).why()).as(reason).isNotEmpty();
            assertThat(Reasons.of("rooms", reason).fix()).as(reason).isNotEmpty();
        }
        assertThat(Reasons.of("rooms", "other")).isEqualTo(new Reasons.Words("", ""));
        assertThat(Reasons.needsAKey("collision")).isTrue();
        assertThat(Reasons.needsAKey("no-key")).isTrue();
        assertThat(Reasons.needsAKey("no-group")).isFalse();
        assertThat(Reasons.needsAKey("pin-unmatched")).isFalse();
        assertThat(Reasons.needsAKey("")).isFalse();
    }
}
