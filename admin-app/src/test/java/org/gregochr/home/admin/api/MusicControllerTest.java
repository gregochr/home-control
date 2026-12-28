package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.gregochr.home.admin.config.AdminApplication;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.MusicData;
import org.gregochr.home.admin.read.MusicHealth;
import org.gregochr.home.admin.read.MusicPageReads;
import org.gregochr.home.admin.read.MusicQuery;
import org.gregochr.home.admin.read.MusicResult;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.testing.Bodies;
import org.gregochr.home.admin.testing.Reads;
import org.gregochr.home.admin.testing.StubSource;
import org.gregochr.home.admin.testing.StubSourceConfig;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.yaml.snakeyaml.Yaml;

/** The Music page through the whole web stack, against a stub source. */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Import(StubSourceConfig.class)
class MusicControllerTest {

    private static final String LINK =
        "https://music.apple.com/gb/playlist/dinner/pl.0123456789abcdef0123456789abcdef";

    private static final String HOSTILE = "\"/><script>x()</script><img src=x onerror=a>' `=";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private StubSource source;

    @AfterEach
    void putTheReadsBack() {
        source.reset();
    }

    private Document page(MockHttpServletRequestBuilder request) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        return Jsoup.parse(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private void answering(MusicResult... results) {
        source.setMusic(query -> Reads.music(query, Bodies.MUSIC_STATE, Bodies.MUSIC_CATALOGUE,
            query.searches() ? new Read.Got<>(List.of(results)) : Reads.missing(CommandsReads.NOT_READ)));
    }

    @Test
    void theOpenedPageShowsTheListAndAnEmptyBoxWithoutRefreshing() throws Exception {
        Document document = page(get("/music"));

        assertThat(document.title()).isEqualTo("Music - Home control admin");
        assertThat(document.select("meta[http-equiv=refresh]")).isEmpty();
        assertThat(document.select("nav a[aria-current]").eachText()).containsExactly("Music");
        assertThat(document.select("table tbody tr td:first-child").eachText()).containsExactly("Calm", "Dinner");
        assertThat(document.select("form")).hasSize(1);
        assertThat(document.select("form").attr("method")).isEqualTo("get");
        assertThat(document.select("form").attr("action")).isEqualTo("/music#search");
        assertThat(document.select("input[name=q]").attr("value")).isEmpty();
        assertThat(document.select("select[name=type] option[selected]").attr("value")).isEqualTo("album");
        assertThat(document.select("select[name=provider] option").eachAttr("value")).containsExactly("apple-music");
        assertThat(source.lastMusicQuery().searches()).isFalse();
    }

    @Test
    void theFormsOwnSubmissionSearchesAndTheAnswerIsShownWithItsLines() throws Exception {
        answering(new MusicResult("apple-music", "track", "12", "A song", "Ann"));

        Document document = page(get("/music").param("provider", "apple-music").param("type", "track")
            .param("q", "  some words ").header("Sec-Fetch-Site", "same-origin"));

        assertThat(source.lastMusicQuery())
            .isEqualTo(new MusicQuery("some words", "track", MusicQuery.Refusal.NONE, true));
        assertThat(document.select("input[name=q]").attr("value")).isEqualTo("some words");
        assertThat(document.select("select[name=type] option[selected]").attr("value")).isEqualTo("track");
        assertThat(document.select("li.card h3").text()).isEqualTo("A song");
        Object yaml = new Yaml().load("entries:\n" + document.select("pre.yaml").first().wholeText());
        assertThat(yaml).asString().contains("a_song", "A song", "id=12", "type=track");
    }

    @ParameterizedTest
    @ValueSource(strings = {"cross-site", "same-site", "Same-Origin", "", "garbage"})
    void anotherSitesRequestShowsTheBoxFilledInAndMakesNoSearch(String fetchSite) throws Exception {
        Document document = page(get("/music").param("q", "some words").header("Sec-Fetch-Site", fetchSite));

        assertThat(source.lastMusicQuery().searches()).isFalse();
        assertThat(document.select("input[name=q]").attr("value")).isEqualTo("some words");
        assertThat(document.select(".banner").text()).contains("came from another website");
    }

    @Test
    void twoFetchSiteHeadersAreNotTheOwnersRequest() throws Exception {
        page(get("/music").param("q", "x").header("Sec-Fetch-Site", "same-origin", "cross-site"));

        assertThat(source.lastMusicQuery().searches()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"same-origin", "none"})
    void theOwnersOwnRequestSearches(String fetchSite) throws Exception {
        page(get("/music").param("q", "x").header("Sec-Fetch-Site", fetchSite));

        assertThat(source.lastMusicQuery().searches()).isTrue();
    }

    @Test
    void aBrowserThatSendsNoSuchHeaderSearchesAndAHeadRequestFollowsTheSameRule() throws Exception {
        page(get("/music").param("q", "x"));
        assertThat(source.lastMusicQuery().searches()).isTrue();

        mvc.perform(head("/music").param("q", "x").header("Sec-Fetch-Site", "cross-site")).andReturn();
        assertThat(source.lastMusicQuery().searches()).isFalse();
    }

    @Test
    void aShareLinkOfMoreThanAHundredCharactersIsSearched() throws Exception {
        page(get("/music").param("q", LINK + "?x=" + "a".repeat(200)));

        assertThat(source.lastMusicQuery().searches()).isTrue();
    }

    @Test
    void anOtherLongTermIsNotSearched() throws Exception {
        Document document = page(get("/music").param("q", "https://example.com/" + "a".repeat(200)));

        assertThat(source.lastMusicQuery().searches()).isFalse();
        assertThat(document.select(".banner").text()).contains("1 to 100 characters");
    }

    @Test
    void aHostileTermIsEscapedWhenPutBackInTheBoxAndOnThePage() throws Exception {
        Document document = page(get("/music").param("q", HOSTILE));

        assertThat(document.select("input[name=q]").attr("value")).isEqualTo(HOSTILE);
        assertThat(document.select("script, img, [onerror]")).isEmpty();
    }

    @Test
    void hostileTextFromTheServiceIsEscapedAndTheLinesStillSayIt() throws Exception {
        String name = "<script>x()</script> \"quoted\" & more";
        source.setMusic(query -> Reads.music(query, """
            {"resources":{"library/home":{"reported":{"list":"<b>ok</b>","problems":[
              {"line":1,"key":null,"reason":"<img src=x>"}]}}}}
            """, """
            {"entries":[{"key":"a","name":"<script>y()</script>","item":{"provider":"<i>","type":"<p>","id":"<u>"},
              "artist":"<svg onload=z()>"}]}
            """, new Read.Got<>(List.of(new MusicResult("apple-music", "album", "\"<1>", name, "<x>")))));

        Document document = page(get("/music").param("q", "x"));

        assertThat(document.select("main script, main img, main svg, main b, main i, main u, [onload]")).isEmpty();
        assertThat(document.select("main td").eachText()).contains("<script>y()</script>", "<svg onload=z()>",
            "A problem this page does not know: <img src=x>");
        @SuppressWarnings("unchecked")
        var yaml = (java.util.Map<String, java.util.Map<String, java.util.Map<String, Object>>>) new Yaml()
            .load("entries:\n" + document.select("pre.yaml").first().wholeText());
        assertThat(yaml.get("entries").values()).singleElement()
            .satisfies(entry -> assertThat(entry.get("name")).isEqualTo(name));
    }

    @Test
    void aMusicServiceThatIsNotSetUpIsSaidSoWithNoForm() throws Exception {
        source.setMusic(query -> new MusicPageReads(query, Reads.sonosState(Bodies.SONOS_STATE),
            Reads.hueState(Bodies.HUE_STATE), false, Reads.missing("not configured"), MusicHealth.NONE,
            new MusicData(Reads.missing("not configured"), Reads.missing("not configured"),
                Reads.missing("not read"), Reads.missing("x"))));

        Document document = page(get("/music").param("q", "x"));

        assertThat(document.select("main").text()).contains("not set up").contains("admin.music-url");
        assertThat(document.select("form")).isEmpty();
        assertThat(document.select(".banner")).isEmpty();
    }

    /** The form sends the browser to the search section, so whatever is said of the search is in that section. */
    @ParameterizedTest
    @ValueSource(strings = {"cross-site", "same-origin"})
    void theBoxItsMessageAndItsResultsAreAllInTheSectionTheFormSendsTheBrowserTo(String fetchSite) throws Exception {
        source.setMusic(query -> Reads.music(query, Bodies.MUSIC_STATE, Bodies.MUSIC_CATALOGUE,
            query.searches() ? Reads.missing("problem busy") : Reads.missing(CommandsReads.NOT_READ)));

        Document document = page(get("/music").param("q", "x").header("Sec-Fetch-Site", fetchSite));

        assertThat(document.select("section#search form")).hasSize(1);
        assertThat(document.select("section#search .banner")).hasSize(1);
        assertThat(document.select(".banner")).hasSize(1);
    }

    @Test
    void anUnsetCountryIsSaidInThatSectionTooAndResultsAreThere() throws Exception {
        source.setMusic(query -> Reads.music(query, Bodies.MUSIC_STATE,
            "{\"providers\":[{\"provider\":\"apple-music\",\"search\":[]}]}", Reads.missing("not read")));
        assertThat(page(get("/music")).select("section#search .banner").text()).contains("music.country");

        answering(new MusicResult("apple-music", "album", "12", "An album", "Ann"));
        assertThat(page(get("/music").param("q", "x")).select("section#search ul.results > li")).hasSize(1);
    }

    @Test
    void theListsTableScrollsByItselfAndOnlyKeysAndIdsBreakAnywhere() throws Exception {
        Document document = page(get("/music"));

        assertThat(document.select("div.scroll > table.list")).hasSize(1);
        assertThat(document.select("table")).hasSize(1);
        assertThat(document.select("table.list .breaks").eachText()).containsExactly("calm", "global_svc_374",
            "dinner", "pl.0123456789abcdef0123456789abcdef");
    }

    @Test
    void tomcatDoesNotLogARequestItCannotRead(@Autowired Environment environment) {
        assertThat(environment.getProperty("logging.level.org.apache.tomcat.util.http.Parameters"))
            .isEqualToIgnoringCase("warn");
        assertThat(environment.getProperty("logging.level.org.apache.coyote.http11.Http11Processor"))
            .isEqualToIgnoringCase("warn");
    }

    @Test
    void aMusicServiceThatIsDownIsSaidSo() throws Exception {
        source.setMusic(query -> new MusicPageReads(query, Reads.sonosState(Bodies.SONOS_STATE),
            Reads.hueState(Bodies.HUE_STATE), false, Reads.missing("not configured"),
            new MusicHealth(true, Reads.missing("unreachable")),
            new MusicData(Reads.missing("unreachable"), Reads.missing("unreachable"),
                Reads.missing("unreachable"), Reads.missing("x"))));

        Document document = page(get("/music").param("q", "x"));

        assertThat(document.select(".banner").eachText()).contains(
            "Music list status could not be read (unreachable).", "Music list could not be read (unreachable).",
            "The music service could not be reached.");
        assertThat(document.select("nav .dots li").eachText()).contains("Music Unreachable");
    }
}
