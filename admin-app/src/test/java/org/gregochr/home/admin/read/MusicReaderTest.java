package org.gregochr.home.admin.read;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.admin.testing.Bodies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MusicReaderTest {

    private static final String ID = "pl.0123456789abcdef0123456789abcdef";

    private static MusicLibrary library(String body) {
        return ((Read.Got<MusicLibrary>) MusicReader.library(Bodies.tree(body))).value();
    }

    private static MusicCatalogue catalogue(String body) {
        return ((Read.Got<MusicCatalogue>) MusicReader.catalogue(Bodies.tree(body))).value();
    }

    @Test
    void theStateGivesHowTheListStandsAndItsProblems() {
        MusicLibrary library = library("""
            {"resources":{"library/home":{"reported":{"list":"stale","problems":[
              {"line":3,"key":"dinner","reason":"no-name"},
              {"line":null,"key":null,"reason":"missing"},
              {"line":"four","key":"Not A Key"}]}}}}
            """);

        assertThat(library.list()).isEqualTo("stale");
        assertThat(library.problems()).containsExactly(new MusicProblem(3, "dinner", "no-name"),
            new MusicProblem(0, "", "missing"), new MusicProblem(0, "", ""));
    }

    @Test
    void aStateWithNoLibrarySaysNothing() {
        assertThat(library("{\"resources\":{}}")).isEqualTo(new MusicLibrary("", List.of()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[]", "{\"resources\":[]}", "3"})
    void aStateThatIsNotAStateIsBadJson(String body) {
        assertThat(MusicReader.library(Bodies.tree(body))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
    }

    @Test
    void theCatalogueGivesEachEntryInOrder() {
        MusicCatalogue catalogue = catalogue(Bodies.MUSIC_CATALOGUE);

        assertThat(catalogue.entries()).containsExactly(
            new MusicEntry("calm", "Calm", "global-player", "station", "global_svc_374", null, ""),
            new MusicEntry("dinner", "Dinner", "apple-music", "playlist", ID, true, ""));
        assertThat(catalogue.searchable()).isTrue();
    }

    @Test
    void anEntryWithoutAKeyIsSkippedAndAnotherTypeIsAnEmptyText() {
        MusicCatalogue catalogue = catalogue("""
            {"entries":[{"name":"No key"},{"key":"Bad Key","name":"x"},
              {"key":"album","name":7,"item":"text","shuffle":"yes","artist":"Ann"}]}
            """);

        assertThat(catalogue.entries()).containsExactly(new MusicEntry("album", "", "", "", "", null, "Ann"));
    }

    @Test
    void onlyAnEmptySearchListForAppleMeansNothingCanBeSearched() {
        assertThat(catalogue("{\"providers\":[{\"provider\":\"apple-music\",\"search\":[]}]}").searchable()).isFalse();
        assertThat(catalogue("{\"providers\":[{\"provider\":\"apple-music\",\"search\":[\"album\"]}]}").searchable())
            .isTrue();
        assertThat(catalogue("{\"providers\":[{\"provider\":\"apple-music\"}]}").searchable()).isTrue();
        assertThat(catalogue("{\"providers\":[{\"provider\":\"global-player\",\"search\":[]}]}").searchable())
            .isTrue();
        assertThat(catalogue("{}").searchable()).isTrue();
    }

    @Test
    void aListThatIsAnObjectAndNotAnArrayGivesNothing() {
        MusicCatalogue catalogue = catalogue("""
            {"entries":{"a":{"key":"a","name":"A"}},"providers":{"x":{"provider":"apple-music","search":[]}}}
            """);

        assertThat(catalogue.entries()).isEmpty();
        assertThat(catalogue.searchable()).isTrue();
        assertThat(library("""
            {"resources":{"library/home":{"reported":{"list":"ok","problems":{"a":{"line":1}}}}}}
            """).problems()).isEmpty();
    }

    @Test
    void aCatalogueThatIsNotAnObjectIsBadJson() {
        assertThat(MusicReader.catalogue(Bodies.tree("[]"))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
    }

    @Test
    void theSearchGivesEachAnswerAndSkipsOneWithNoItem() {
        Read<List<MusicResult>> read = MusicReader.search(Bodies.tree("""
            {"results":[
              {"item":{"provider":"apple-music","type":"album","id":"12"},"name":"An album","artist":"An artist"},
              {"item":{"provider":"apple-music","type":"playlist","id":"%s"},"name":null,"artist":null},
              {"name":"No item"},
              {"item":{"provider":"apple-music","type":"album"}},
              {"item":{"provider":"apple-music","id":"9"}},
              {"item":{"type":"album","id":"9"}}]}
            """.formatted(ID)));

        assertThat(((Read.Got<List<MusicResult>>) read).value()).containsExactly(
            new MusicResult("apple-music", "album", "12", "An album", "An artist"),
            new MusicResult("apple-music", "playlist", ID, "", ""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[]", "{\"results\":{}}"})
    void anAnswerWithNoResultsListIsBadJson(String body) {
        assertThat(MusicReader.search(Bodies.tree(body))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
    }

    @Test
    void noRecordPrintsAnIdOrAName() {
        assertThat(new MusicResult("apple-music", "album", "secret-id", "secret name", "secret").toString())
            .isEqualTo("MusicResult[apple-music:album]");
        assertThat(new MusicEntry("dinner", "secret name", "apple-music", "album", "secret-id", null, "").toString())
            .isEqualTo("MusicEntry[dinner]");
    }

    @Test
    void theStationsAreTheFavouritesThatNameOneEachOnceAndNoOtherItem() {
        Read<List<MusicStation>> read = MusicReader.stations(Bodies.tree("""
            {"favourites":[
              {"name":"Calm","item":{"provider":"global-player","type":"station","id":"global_svc_374"}},
              {"name":"Calm too","item":{"provider":"global-player","type":"station","id":"global_svc_374"}},
              {"item":{"provider":"global-player","type":"station","id":"global_svc_9"}},
              {"name":"Album","item":{"provider":"apple-music","type":"album","id":"1"}},
              {"name":"Odd type","item":{"provider":"global-player","type":"album","id":"global_svc_1"}},
              {"name":"Odd id","item":{"provider":"global-player","type":"station","id":"<b>"}},
              {"name":"Plain","item":null},
              {"name":"Stream"}]}
            """));

        assertThat(read).isEqualTo(new Read.Got<>(List.of(new MusicStation("global_svc_374", "Calm"),
            new MusicStation("global_svc_9", ""))));
    }

    @Test
    void aCatalogueWithoutFavouritesIsABadAnswerNotAnEmptyList() {
        assertThat(MusicReader.stations(Bodies.tree("{}"))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
    }

    @Test
    void aStationsTextNamesNothing() {
        assertThat(new MusicStation("global_svc_374", "Calm").toString()).isEqualTo("MusicStation[]");
    }
}
