package org.gregochr.home.admin.read;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.admin.testing.Bodies;
import org.junit.jupiter.api.Test;

class CatalogueReaderTest {

    private static Catalogue sonos(String body) {
        return ((Read.Got<Catalogue>) CatalogueReader.sonos(Bodies.tree(body))).value();
    }

    private static Catalogue hue(String body) {
        return ((Read.Got<Catalogue>) CatalogueReader.hue(Bodies.tree(body))).value();
    }

    @Test
    void sonosRoomsAndFavouritesAreNamed() {
        Catalogue catalogue = sonos(Bodies.SONOS_CATALOGUE);

        assertThat(catalogue.entries()).containsExactly(
            CatalogueEntry.plain("rooms", "lounge", "Lounge", "0123456789abcdef", false),
            CatalogueEntry.plain("rooms", "bed1", "Bedroom", "fedcba9876543210", true),
            new CatalogueEntry("favourites", "radio_one", "Radio One", "fedcba9876543210", true, "radio", true,
                "0f1e2d3c4b5a6978", "", null));
        assertThat(catalogue.nameOf("rooms", "lounge")).isEqualTo("Lounge");
        assertThat(catalogue.nameOf("favourites", "radio_one")).isEqualTo("Radio One");
    }

    @Test
    void hueRoomsZonesScenesAndLightsAreNamed() {
        Catalogue catalogue = hue(Bodies.HUE_CATALOGUE);

        assertThat(catalogue.entries()).containsExactly(
            CatalogueEntry.plain("rooms", "lounge", "Lounge", "0123456789abcdef", false),
            CatalogueEntry.plain("zones", "bed_zone", "Bed zone", "fedcba9876543210", true),
            new CatalogueEntry("scenes", "lounge_relax", "Relax", "00112233445566ff", false, "", null, "",
                "rooms/lounge",
                35.5),
            CatalogueEntry.plain("lights", "lounge_lamp", "Lounge lamp", "ffeeddccbbaa9988", false));
    }

    @Test
    void anObjectOfEntriesIsNotAListAndIsIgnored() {
        assertThat(sonos("{\"rooms\":{\"x\":{\"key\":\"a\",\"name\":\"A\"}}}").entries()).isEmpty();
    }

    @Test
    void theListsEachServiceHasAreTheOnlyOnesRead() {
        String both = "{\"rooms\":[{\"key\":\"a\",\"name\":\"A\"}],\"zones\":[{\"key\":\"z\",\"name\":\"Z\"}],"
            + "\"favourites\":[{\"key\":\"f\",\"name\":\"F\"}],\"scenes\":[{\"key\":\"s\",\"name\":\"S\"}],"
            + "\"lights\":[{\"key\":\"l\",\"name\":\"L\"}]}";

        assertThat(sonos(both).entries()).extracting(CatalogueEntry::kind).containsExactly("rooms", "favourites");
        assertThat(hue(both).entries()).extracting(CatalogueEntry::kind)
            .containsExactly("rooms", "zones", "scenes", "lights");
    }

    @Test
    void aMissingListIsAnEmptyList() {
        assertThat(sonos("{}").entries()).isEmpty();
        assertThat(hue("{\"rooms\":[{\"key\":\"a\",\"name\":\"A\"}]}").entries()).hasSize(1);
    }

    @Test
    void aListThatIsNotAnArrayIsIgnored() {
        assertThat(sonos("{\"rooms\":{\"key\":\"a\",\"name\":\"A\"},\"favourites\":\"x\"}").entries()).isEmpty();
    }

    @Test
    void anEntryWithoutAValidKeyIsSkippedAndAnUnnamedOneIsKeptWithAnEmptyName() {
        Catalogue catalogue = sonos("""
            {"rooms":[{"name":"No key"},{"key":"Bad Key","name":"Bad"},{"key":5,"name":"Number"},
              {"key":"ok_one"},{"key":"ok_two","name":7},"text",null]}
            """);

        assertThat(catalogue.entries()).containsExactly(CatalogueEntry.plain("rooms", "ok_one", "", "", null),
            CatalogueEntry.plain("rooms", "ok_two", "", "", null));
    }

    @Test
    void aNameFallsBackToTheKeyWhenTheEntryHasNoName() {
        Catalogue catalogue = sonos("{\"rooms\":[{\"key\":\"ok_one\"}]}");

        assertThat(catalogue.nameOf("rooms", "ok_one")).isEqualTo("ok_one");
        assertThat(catalogue.nameOf("rooms", "unknown_key")).isEqualTo("unknown_key");
        assertThat(catalogue.nameOf("favourites", "ok_one")).as("a key in another list is not this kind's")
            .isEqualTo("ok_one");
    }

    @Test
    void theSameKeyInTwoKindsKeepsItsOwnName() {
        Catalogue catalogue = hue("{\"rooms\":[{\"key\":\"lounge\",\"name\":\"Room\"}],"
            + "\"zones\":[{\"key\":\"lounge\",\"name\":\"Zone\"}]}");

        assertThat(catalogue.nameOf("rooms", "lounge")).isEqualTo("Room");
        assertThat(catalogue.nameOf("zones", "lounge")).isEqualTo("Zone");
    }

    @Test
    void unknownFieldsAreIgnoredAndTextIsCleaned() {
        Catalogue catalogue = sonos("{\"future\":1,\"rooms\":[{\"key\":\"a\",\"name\":\"A\\u0007B\",\"x\":{}}]}");

        assertThat(catalogue.nameOf("rooms", "a")).isEqualTo("AB");
    }

    @Test
    void aBodyThatIsNotAnObjectIsBadJson() {
        assertThat(CatalogueReader.sonos(Bodies.tree("[]"))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
        assertThat(CatalogueReader.hue(Bodies.tree("3"))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
    }

    @Test
    void theEmptyCatalogueNamesNothing() {
        assertThat(Catalogue.EMPTY.nameOf("rooms", "lounge")).isEqualTo("lounge");
    }

    @Test
    void pinnedIsReadAsTrueFalseOrUnknown() {
        Catalogue catalogue = hue("""
            {"rooms":[{"key":"a","pinned":true},{"key":"b","pinned":false},{"key":"c"},{"key":"d","pinned":"yes"},
              {"key":"e","pinned":null}]}
            """);

        assertThat(catalogue.entries()).extracting(CatalogueEntry::pinned).containsExactly(true, false, null, null,
            null);
    }

    @Test
    void anIdThatIsNotSixteenLowerCaseHexCharactersIsEmpty() {
        Catalogue catalogue = sonos("""
            {"rooms":[{"key":"a","id":"0123456789abcdef"},{"key":"b","id":"0123456789ABCDEF"},
              {"key":"c","id":"0123456789abcde"},{"key":"d","id":"0123456789abcdef0"},{"key":"e","id":7},
              {"key":"f","id":"x\\ny"},{"key":"g"}]}
            """);

        assertThat(catalogue.entries()).extracting(CatalogueEntry::id).containsExactly("0123456789abcdef", "", "", "",
            "", "", "");
    }

    @Test
    void unresolvedEntriesAreReadWithTheirKindIdReasonAndKey() {
        Catalogue catalogue = hue("""
            {"unresolved":[
              {"kind":"scenes","id":"0123456789abcdef","reason":"no-group","key":null},
              {"kind":"lights","id":"fedcba9876543210","reason":"pin-unmatched","key":"lamp"},
              {"kind":"rooms","reason":"collision"},
              {"kind":"rooms","id":"not an id","reason":"no-key","key":"Bad Key"}]}
            """);

        assertThat(catalogue.unresolved()).containsExactly(
            new Unresolved("scenes", "0123456789abcdef", "no-group", ""),
            new Unresolved("lights", "fedcba9876543210", "pin-unmatched", "lamp"),
            new Unresolved("rooms", "", "collision", ""),
            new Unresolved("rooms", "", "no-key", ""));
    }

    @Test
    void anUnresolvedEntryWithoutAKindOrAReasonIsSkipped() {
        Catalogue catalogue = sonos("""
            {"unresolved":[{"reason":"collision"},{"kind":"rooms"},{"kind":3,"reason":"x"},{"kind":"rooms","reason":4},
              "text",null,{"kind":"household","reason":"ambiguous"}]}
            """);

        assertThat(catalogue.unresolved()).containsExactly(new Unresolved("household", "", "ambiguous", ""));
    }

    @Test
    void unresolvedTextIsCleaned() {
        Catalogue catalogue = sonos("{\"unresolved\":[{\"kind\":\"ro\\u0007oms\",\"reason\":\"co\\u0000llision\"}]}");

        assertThat(catalogue.unresolved()).containsExactly(new Unresolved("rooms", "", "collision", ""));
    }

    @Test
    void anUnresolvedListThatIsNotAnArrayIsEmpty() {
        assertThat(sonos("{\"unresolved\":{\"a\":{\"kind\":\"rooms\",\"reason\":\"x\"}}}").unresolved()).isEmpty();
        assertThat(sonos("{}").unresolved()).isEmpty();
    }

    @Test
    void householdsAreReadWithTheirPlayersAndWhetherTheyAreChosen() {
        Catalogue catalogue = sonos("""
            {"households":[{"id":"00112233445566ff","players":3,"chosen":true},
              {"id":"ffeeddccbbaa9988","players":null,"chosen":false},{"id":"aabbccddeeff0011"},
              {"id":"bad","players":2,"chosen":true},{"players":1},"text"]}
            """);

        assertThat(catalogue.households()).containsExactly(new Household("00112233445566ff", 3, true),
            new Household("ffeeddccbbaa9988", null, false), new Household("aabbccddeeff0011", null, false));
    }

    @Test
    void aHouseholdsListThatIsNotAnArrayIsEmptyAndHueHasNone() {
        assertThat(sonos("{\"households\":{\"a\":{\"id\":\"00112233445566ff\"}}}").households()).isEmpty();
        assertThat(hue(Bodies.HUE_CATALOGUE).households()).isEmpty();
        assertThat(hue(Bodies.HUE_CATALOGUE).unresolved()).isEmpty();
    }
}
