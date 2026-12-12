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

        assertThat(catalogue.entries()).containsExactly(new CatalogueEntry("rooms", "lounge", "Lounge"),
            new CatalogueEntry("rooms", "bed1", "Bedroom"), new CatalogueEntry("favourites", "radio_one", "Radio One"));
        assertThat(catalogue.nameOf("rooms", "lounge")).isEqualTo("Lounge");
        assertThat(catalogue.nameOf("favourites", "radio_one")).isEqualTo("Radio One");
    }

    @Test
    void hueRoomsZonesScenesAndLightsAreNamed() {
        Catalogue catalogue = hue(Bodies.HUE_CATALOGUE);

        assertThat(catalogue.entries()).containsExactly(new CatalogueEntry("rooms", "lounge", "Lounge"),
            new CatalogueEntry("zones", "bed_zone", "Bed zone"), new CatalogueEntry("scenes", "lounge_relax", "Relax"),
            new CatalogueEntry("lights", "lounge_lamp", "Lounge lamp"));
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

        assertThat(catalogue.entries()).containsExactly(new CatalogueEntry("rooms", "ok_one", ""),
            new CatalogueEntry("rooms", "ok_two", ""));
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
}
