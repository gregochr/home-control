package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.Health;
import org.gregochr.home.admin.read.MusicData;
import org.gregochr.home.admin.read.MusicHealth;
import org.gregochr.home.admin.read.MusicPageReads;
import org.gregochr.home.admin.read.MusicQuery;
import org.gregochr.home.admin.read.MusicResult;
import org.gregochr.home.admin.read.MusicStation;
import org.gregochr.home.admin.read.MusicStatusReads;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.testing.Bodies;
import org.gregochr.home.admin.testing.Reads;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class MusicPageTest {

    private static final String NOTHING_SEARCHABLE =
        "{\"entries\":[],\"providers\":[{\"provider\":\"apple-music\",\"search\":[]}]}";

    private static MusicQuery query(String q) {
        return MusicQuery.parse(null, null, q, null, text -> false);
    }

    private static MusicPage page(MusicQuery query, String state, String catalogue, Read<List<MusicResult>> search) {
        return MusicPage.of(Reads.music(query, state, catalogue, search));
    }

    private static MusicPage allWell(MusicQuery query, Read<List<MusicResult>> search) {
        return page(query, Bodies.MUSIC_STATE, Bodies.MUSIC_CATALOGUE, search);
    }

    private static Read<List<MusicResult>> results(MusicResult... results) {
        return new Read.Got<>(List.of(results));
    }

    @Test
    void theListIsShownInTheFilesOrderWithItsStatus() {
        MusicPage page = MusicPage.of(Reads.musicAllWell(query(null)));

        assertThat(page.entries()).containsExactly(
            new MusicEntryRow("Calm", "calm", "global-player / station", "global_svc_374", "-", "-"),
            new MusicEntryRow("Dinner", "dinner", "apple-music / playlist",
                "pl.0123456789abcdef0123456789abcdef", "Yes", "-"));
        assertThat(page.statusRead()).isTrue();
        assertThat(page.statusName()).isEqualTo("ok");
        assertThat(page.statusTone()).isEqualTo("good");
        assertThat(page.statusText()).isEqualTo("The list is what the file says.");
        assertThat(page.hasProblems()).isFalse();
        assertThat(page.listEmpty()).isFalse();
        assertThat(page.banners()).isEmpty();
        assertThat(page.frame().frameRefreshes()).isFalse();
        assertThat(page.frame().frameNav()).filteredOn(Frame.Nav::navCurrent).extracting(Frame.Nav::navText)
            .containsExactly("Music");
        assertThat(page.frame().frameDots()).extracting(Dot::dotName).containsExactly("Sonos", "Hue", "Deck", "Music");
    }

    @Test
    void aShuffleOfFalseSaysNoAndAnArtistIsShown() {
        MusicPage page = page(query(null), Bodies.MUSIC_STATE, """
            {"entries":[{"key":"a","name":"A","item":{"provider":"p","type":"t","id":"i"},"shuffle":false,
              "artist":"Ann"}]}
            """, Reads.missing("x"));

        assertThat(page.entries()).containsExactly(new MusicEntryRow("A", "a", "p / t", "i", "No", "Ann"));
    }

    static Stream<Arguments> statuses() {
        String unknown = "The music service did not say how its list stands.";
        return Stream.of(Arguments.of("stale", "stale", "The file is wrong, so the last good list is shown."),
            Arguments.of("incomplete", "incomplete",
                "No right file has been read since the music service started, so the list may lack entries."),
            Arguments.of("", "unknown", unknown), Arguments.of("other", "unknown", unknown));
    }

    @ParameterizedTest
    @MethodSource("statuses")
    void eachStatusSaysWhatItMeans(String list, String name, String text) {
        MusicPage page = page(query(null), """
            {"resources":{"library/home":{"reported":{"list":"%s"}}}}
            """.formatted(list), Bodies.MUSIC_CATALOGUE, Reads.missing("x"));

        assertThat(page.statusName()).isEqualTo(name);
        assertThat(page.statusTone()).isEqualTo("warn");
        assertThat(page.statusText()).isEqualTo(text);
    }

    @Test
    void theFilesProblemsAreShownInPlainWords() {
        MusicPage page = page(query(null), """
            {"resources":{"library/home":{"reported":{"list":"stale","problems":[
              {"line":3,"key":"dinner","reason":"no-name"},{"line":null,"key":null,"reason":"missing"},
              {"line":1,"key":null,"reason":"new-one"}]}}}}
            """, Bodies.MUSIC_CATALOGUE, Reads.missing("x"));

        assertThat(page.hasProblems()).isTrue();
        assertThat(page.problems()).containsExactly(
            new MusicProblemRow("Line 3", "dinner", "The entry has no name."),
            new MusicProblemRow("The file", "", "There is no list file."),
            new MusicProblemRow("Line 1", "", "A problem this page does not know: new-one"));
    }

    /** Every reason music-service documents has words: docs/API.md's list, read so a new one cannot be missed. */
    @Test
    void everyReasonTheApiDocumentsHasWords() throws IOException {
        String api = Files.readString(Path.of("..", "docs", "API.md"));
        Matcher section = Pattern.compile("The reasons are:(.*?)Ignore a reason", Pattern.DOTALL).matcher(api);
        assertThat(section.find()).isTrue();
        Matcher reason = Pattern.compile("`([a-z0-9-]+)`").matcher(section.group(1));
        List<String> reasons = reason.results().map(result -> result.group(1)).toList();

        assertThat(reasons).hasSize(25);
        assertThat(reasons).allSatisfy(each -> assertThat(MusicWords.reason(each))
            .as(each).doesNotStartWith("A problem this page does not know"));
    }

    @Test
    void anEmptyListSaysSoAndAFailedReadShowsABannerAndNeitherSays() {
        MusicPage empty = page(query(null), Bodies.MUSIC_STATE, "{\"entries\":[]}", Reads.missing("x"));
        assertThat(empty.listEmpty()).isTrue();
        assertThat(empty.listRead()).isTrue();

        MusicPage down = MusicPage.of(new MusicPageReads(query(null), Reads.missing("x"), Reads.missing("x"), false,
            Reads.missing("x"), new MusicHealth(true, Reads.missing("unreachable")),
            new MusicData(Reads.missing("unreachable"), Reads.missing("timeout"), Reads.missing("x"),
                Reads.missing("x"))));

        assertThat(down.banners()).extracting(Banner::bannerText).containsExactly(
            "Music list status could not be read (unreachable).", "Music list could not be read (timeout).",
            "Stations from sonos-service could not be read (x).");
        assertThat(down.listRead()).isFalse();
        assertThat(down.listEmpty()).isFalse();
        assertThat(down.statusRead()).isFalse();
        assertThat(down.entries()).isEmpty();
        assertThat(down.configured()).isTrue();
    }

    @Test
    void aServiceThatIsNotSetUpShowsNoBannerNoDotAndNoList() {
        MusicPage page = MusicPage.of(new MusicPageReads(query("words"), Reads.sonosState(Bodies.SONOS_STATE),
            Reads.hueState(Bodies.HUE_STATE), false, Reads.missing("not configured"), MusicHealth.NONE,
            new MusicData(Reads.missing("not configured"), Reads.missing("not configured"),
                Reads.missing(CommandsReads.NOT_READ), Reads.missing("x"))));

        assertThat(page.configured()).isFalse();
        assertThat(page.banners()).isEmpty();
        assertThat(page.frame().frameDots()).extracting(Dot::dotName).containsExactly("Sonos", "Hue");
    }

    @Test
    void theMusicDotSaysUpDownOrUnreachable() {
        assertThat(dot(new Read.Got<>(new Health("UP")))).isEqualTo("Up");
        assertThat(dot(new Read.Got<>(new Health("DOWN")))).isEqualTo("Down");
        assertThat(dot(Reads.missing("unreachable"))).isEqualTo("Unreachable");
    }

    private static String dot(Read<Health> health) {
        MusicPageReads well = Reads.musicAllWell(query(null));
        MusicPage page = MusicPage.of(new MusicPageReads(well.query(), well.sonosState(), well.hueState(),
            well.deckConfigured(), well.deck(), new MusicHealth(true, health), well.data()));
        return page.frame().frameDots().stream().filter(each -> each.dotName().equals("Music")).findFirst()
            .orElseThrow().dotLabel();
    }

    private static MusicPage withStations(Read<List<MusicStation>> stations) {
        MusicPageReads well = Reads.musicAllWell(query(null));
        return MusicPage.of(new MusicPageReads(well.query(), well.sonosState(), well.hueState(), well.deckConfigured(),
            well.deck(), well.music(), new MusicData(well.data().library(), well.data().catalogue(),
                well.data().search(), stations)));
    }

    @Test
    void eachStationHasLinesToCopyUnderAKeyThatIsNotInUse() {
        MusicPage page = withStations(new Read.Got<>(List.of(new MusicStation("global_svc_374", "Calm"),
            new MusicStation("global_svc_9", ""))));

        assertThat(page.stations()).extracting(MusicResultRow::resultName).containsExactly("Calm", "global_svc_9");
        assertThat(page.stations().getFirst().resultYaml()).contains("\"calm_2\":", "global-player", "station",
            "global_svc_374");
        assertThat(page.stations().getLast().resultYaml()).contains("name: \"\"", "global_svc_9");
        assertThat(page.noStations()).isFalse();
    }

    @Test
    void noStationsIsSaidOnlyWhenTheyWereRead() {
        assertThat(withStations(new Read.Got<>(List.of())).noStations()).isTrue();

        MusicPage unread = withStations(Reads.missing("timeout"));
        assertThat(unread.noStations()).isFalse();
        assertThat(unread.stations()).isEmpty();
        assertThat(unread.banners()).extracting(Banner::bannerText)
            .containsExactly("Stations from sonos-service could not be read (timeout).");
    }

    @Test
    void theBoxKeepsTheTermAndTheTypeChosen() {
        MusicSearchPanel albums = allWell(query("some words"), results()).panel();
        MusicSearchPanel tracks = allWell(MusicQuery.parse(null, "track", "x", null, t -> false), results()).panel();

        assertThat(albums.searchTerm()).isEqualTo("some words");
        assertThat(albums.typeAlbum()).isTrue();
        assertThat(albums.typeTrack()).isFalse();
        assertThat(tracks.typeAlbum()).isFalse();
        assertThat(tracks.typeTrack()).isTrue();
    }

    @Test
    void aSearchThatFindsNothingSaysSoAndNothingElseDoes() {
        assertThat(allWell(query("x"), results()).panel().searchNoResults()).isTrue();
        assertThat(allWell(query(null), Reads.missing("not read")).panel().searchNoResults()).isFalse();
        assertThat(allWell(query(""), Reads.missing("not read")).panel().searchNoResults()).isFalse();
        assertThat(allWell(query("x"), Reads.missing("timeout")).panel().searchNoResults()).isFalse();
    }

    @Test
    void anOpenedPageSaysNothingUnderTheBox() {
        MusicSearchPanel panel = allWell(query(null), Reads.missing("not read")).panel();

        assertThat(panel.searchHasMessage()).isFalse();
        assertThat(panel.results()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        problem busy               | The music service is busy with other searches. Try again in a moment.
        problem invalid-request    | The music service did not accept that search.
        problem shutting-down      | The music service is stopping. Try again in a moment.
        timeout                    | The music service did not answer in time.
        unreachable                | The music service could not be reached.
        too-large                  | The music service's answer was too large to read.
        bad-json                   | The music service's answer could not be understood.
        status 500                 | The search failed (status 500).
        problem internal           | The search failed (problem internal).
        """)
    void eachFailedSearchIsSaidInPlainWords(String why, String words) {
        MusicSearchPanel panel = allWell(query("x"), new Read.Missing<>(why)).panel();

        assertThat(panel.searchMessage()).isEqualTo(words);
        assertThat(panel.searchHasMessage()).isTrue();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        spotify | album | x     | Only Apple Music can be searched.
                | song  | x     | Search for albums or for tracks.
                |       | ''    | Type something to search for.
        """)
    void eachRefusedQueryIsSaidInPlainWords(String provider, String type, String q, String words) {
        MusicQuery query = MusicQuery.parse(provider, type, q, null, t -> false);

        assertThat(allWell(query, Reads.missing("not read")).panel().searchMessage()).isEqualTo(words);
    }

    @Test
    void aTooLongTermAndAnotherSitesRequestAreSaidInPlainWords() {
        assertThat(allWell(query("a".repeat(101)), Reads.missing("not read")).panel().searchMessage()).isEqualTo(
            "A search is 1 to 100 characters, with no control characters, or an Apple Music share link.");
        MusicQuery cross = MusicQuery.parse(null, null, "x", "cross-site", t -> false);
        assertThat(allWell(cross, Reads.missing("not read")).panel().searchMessage()).isEqualTo(
            "This search was not run, because the request came from another website. Press Search to run it.");
    }

    @Test
    void anAppleFailureMentionsTheUnsetCountryToo() {
        MusicSearchPanel panel = allWell(query("x"), new Read.Missing<>("problem source-unavailable")).panel();

        assertThat(panel.searchMessage()).isEqualTo("Apple did not give a usable answer, so there are no results. "
            + "The same is said when music.country is not set in config.yaml.");
    }

    @Test
    void withNoCountryThePageSaysThatIsWhyWhateverWasAsked() {
        for (String q : Arrays.asList(null, "x", "")) {
            MusicSearchPanel panel = page(query(q), Bodies.MUSIC_STATE, NOTHING_SEARCHABLE, Reads.missing("not read"))
                .panel();

            assertThat(panel.searchMessage()).isEqualTo(MusicSearchPanels.NO_COUNTRY);
        }
    }

    @Test
    void eachAnswerHasItsNameArtistAndTheLinesToCopy() {
        MusicPage page = allWell(query("x"), results(
            new MusicResult("apple-music", "album", "12", "Dinner", "Ann"),
            new MusicResult("apple-music", "album", "13", "Dinner", ""),
            new MusicResult("apple-music", "playlist", "pl.0123", "", "")));

        List<MusicResultRow> rows = page.panel().results();
        assertThat(page.panel().searchNoResults()).isFalse();

        assertThat(rows).extracting(MusicResultRow::resultName).containsExactly("Dinner", "Dinner",
            "No name (a share link has none)");
        assertThat(rows).extracting(MusicResultRow::resultArtist).containsExactly("Ann", "", "");
        assertThat(rows).extracting(MusicResultRow::resultHasArtist).containsExactly(true, false, false);
        // The list already has dinner, and the second answer must not take the first's key either.
        assertThat(rows.get(0).resultYaml())
            .isEqualTo(MusicYaml.entry("dinner_2", "Dinner", "apple-music", "album", "12"));
        assertThat(rows.get(1).resultYaml())
            .isEqualTo(MusicYaml.entry("dinner_3", "Dinner", "apple-music", "album", "13"));
        assertThat(rows.get(2).resultYaml())
            .isEqualTo(MusicYaml.entry("playlist", "", "apple-music", "playlist", "pl.0123"));
    }

    @Test
    void aKeyTheFileIsFaultedForIsNotSuggestedEither() {
        MusicPage page = page(query("x"), """
            {"resources":{"library/home":{"reported":{"list":"stale","problems":[
              {"line":3,"key":"jazz","reason":"no-name"},{"line":4,"key":null,"reason":"bad-key"}]}}}}
            """, Bodies.MUSIC_CATALOGUE, results(new MusicResult("apple-music", "album", "1", "Jazz", "")));

        assertThat(page.panel().results().get(0).resultYaml()).startsWith("  \"jazz_2\":");
    }

    /** With neither read, no key is known to be taken, and the answers still get their lines. */
    @Test
    void aSearchIsShownWhenTheListCannotBeRead() {
        MusicPageReads well = Reads.musicAllWell(query("x"));
        MusicPage page = MusicPage.of(new MusicPageReads(well.query(), well.sonosState(), well.hueState(), true,
            well.deck(), well.music(), new MusicData(Reads.missing("timeout"), Reads.missing("timeout"),
                results(new MusicResult("apple-music", "album", "1", "Dinner", "")), Reads.missing("x"))));

        assertThat(page.panel().results()).singleElement()
            .satisfies(row -> assertThat(row.resultYaml()).startsWith("  \"dinner\":"));
    }

    /** The Commands page's health cards read the music list, so a failed read of it is a banner there too. */
    @Test
    void theCommandsPageSaysWhenTheMusicListCouldNotBeReadAndOnlyIfTheServiceIsSetUp() {
        CommandsReads well = Reads.commandsAllWell(CommandsQuery.NONE);
        CommandsReads down = new CommandsReads(well.query(), well.sonos(), well.hue(), true, well.deck(),
            well.detail(), new MusicStatusReads(new MusicHealth(true, Reads.missing("unreachable")),
                Reads.missing("unreachable")));

        assertThat(CommandsPage.of(down, 15).banners()).extracting(Banner::bannerText)
            .contains("Music list could not be read (unreachable).");
        assertThat(CommandsPage.of(down, 15).frame().frameDots()).extracting(Dot::dotName).contains("Music");
        assertThat(CommandsPage.of(well, 15).banners()).extracting(Banner::bannerText)
            .noneMatch(text -> text.startsWith("Music"));
    }

    @Test
    void theModelHoldsEveryPartUnderTheTemplatesName() {
        MusicPage page = MusicPage.of(Reads.musicAllWell(query(null)));

        assertThat(page.model()).containsExactly(entry("frame", page.frame()), entry("banners", page.banners()),
            entry("configured", true), entry("statusRead", true), entry("statusName", "ok"),
            entry("statusTone", "good"), entry("statusText", page.statusText()), entry("hasProblems", false),
            entry("problems", page.problems()), entry("listRead", true), entry("listEmpty", false),
            entry("entries", page.entries()), entry("noStations", true), entry("hasStations", false),
            entry("stations", page.stations()),
            entry("panel", page.panel()));
    }

    @Test
    void theRowsPrintNothingPrivate() {
        MusicPage page = allWell(query("secret"), results(
            new MusicResult("apple-music", "album", "secret-id", "secret", "secret")));

        assertThat(page.panel().toString()).isEqualTo("MusicSearchPanel[1 results]");
        assertThat(page.panel().results().get(0).toString()).isEqualTo("MusicResultRow[]");
        assertThat(page.entries().get(1).toString()).isEqualTo("MusicEntryRow[dinner]");
    }
}
