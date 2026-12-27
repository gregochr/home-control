package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;

import java.nio.charset.StandardCharsets;

import org.gregochr.home.admin.config.AdminApplication;
import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.MusicHealth;
import org.gregochr.home.admin.testing.Reads;
import org.gregochr.home.admin.testing.StubSource;
import org.gregochr.home.admin.testing.StubSourceConfig;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** The Devices page through the whole web stack, against a stub source. */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Import(StubSourceConfig.class)
class DevicesControllerTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private StubSource source;

    @AfterEach
    void putTheReadsBack() {
        source.reset();
    }

    private Document page() throws Exception {
        MvcResult result = mvc.perform(get("/")).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return Jsoup.parse(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void theDevicesPageIsHtmlWithTheTitleAndTheStylesheet() throws Exception {
        MvcResult result = mvc.perform(get("/")).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(MediaType.parseMediaType(result.getResponse().getContentType()))
            .isEqualTo(MediaType.parseMediaType("text/html;charset=UTF-8"));
        Document document = Jsoup.parse(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(document.title()).isEqualTo("Devices - Home control admin");
        assertThat(document.select("link[rel=stylesheet]").attr("href")).isEqualTo("/static/admin.css");
        assertThat(document.select("h1").text()).isEqualTo("Devices");
        assertThat(document.select("html").attr("lang")).isEqualTo("en");
    }

    @Test
    void theRefreshMetaIsThereWithFifteenSecondsByDefault() throws Exception {
        Element refresh = page().selectFirst("meta[http-equiv=refresh]");

        assertThat(refresh).isNotNull();
        assertThat(refresh.attr("content")).isEqualTo("15");
    }

    @Test
    void theSidebarHasTheLinksWithDevicesCurrentAndTheDots() throws Exception {
        Document document = page();

        assertThat(document.select("nav a").eachAttr("href")).containsExactly("/", "/catalogue", "/music",
            "/commands", "/discovery");
        assertThat(document.select("nav a").text()).isEqualTo("Devices Favourites and scenes Music Commands Discovery");
        assertThat(document.select("nav a[aria-current]").eachText()).containsExactly("Devices");
        assertThat(document.select("nav .dots li").eachText()).containsExactly("Sonos Online", "Hue Online",
            "Deck Up");
        assertThat(document.select("nav .dots .dot").eachAttr("class")).containsExactly("dot good", "dot good",
            "dot good");
    }

    @Test
    void theStatsRowShowsTheFourCounts() throws Exception {
        assertThat(page().select(".stats li").eachText()).containsExactly("2 Rooms playing", "1 of 2 Light groups on",
            "2 Commands in flight", "1 Offline");
    }

    @Test
    void theRoomCardsAreStructuredAndEscaped() throws Exception {
        Element lounge = page().select("#sonos-heading ~ ul.cards > li").stream()
            .filter(card -> card.select("h3").text().startsWith("Lounge")).findFirst().orElseThrow();

        assertThat(lounge.select("h3 .pill").text()).isEqualTo("Online");
        assertThat(lounge.select("h3 .pill").hasClass("good")).isTrue();
        assertThat(lounge.select(".tile").text()).isEqualTo("L");
        assertThat(lounge.select(".path").text()).isEqualTo("/v1/rooms/lounge");
        assertThat(lounge.select(".track").text()).isEqualTo("Example Artist – Example Song");
        assertThat(lounge.select("h3 .playing[role=img]").attr("aria-label")).isEqualTo("Playing");
        assertThat(lounge.select("meter").attr("value")).isEqualTo("18");
        assertThat(lounge.select(".detail").eachText()).contains("Source: radio", "Favourite: Radio One",
            "leads Bedroom");
        assertThat(lounge.select(".detail:contains(Volume)").text()).isEqualTo("Volume 18 % → 22 % 18 % → 22 %");
        assertThat(lounge.select(".activity").text()).isEqualTo("pending");
    }

    @Test
    void aRoomWithArtShowsTheImageOverItsTileAndOneWithNoneKeepsTheTileAlone() throws Exception {
        Document document = page();
        Element lounge = document.select("#sonos-heading ~ ul.cards > li").stream()
            .filter(card -> card.select("h3").text().startsWith("Lounge")).findFirst().orElseThrow();
        Element bedroom = document.select("#sonos-heading ~ ul.cards > li").stream()
            .filter(card -> card.select("h3").text().startsWith("Bedroom")).findFirst().orElseThrow();

        assertThat(lounge.select(".tile img").attr("src")).isEqualTo("/art/sonos/rooms/lounge?v=0f1e2d3c4b5a6978");
        assertThat(lounge.select(".tile img").attr("alt")).isEmpty();
        assertThat(lounge.select(".tile").text()).as("the tile's letter is still there beneath the image")
            .isEqualTo("L");
        assertThat(bedroom.select(".tile img")).isEmpty();
        assertThat(bedroom.select(".tile").text()).isEqualTo("B");
    }

    @Test
    void theSleepingAndGoneRoomsHaveTheirPills() throws Exception {
        Document document = page();

        assertThat(document.select("#sonos-heading ~ ul.cards h3").eachText()).containsExactly("Bedroom Online",
            "guest_room Asleep", "Lounge Online", "study Gone");
    }

    @Test
    void theHueCardsAreStructured() throws Exception {
        Element lounge = page().select("#hue-heading ~ ul.cards > li").stream()
            .filter(card -> card.select("h3").text().startsWith("Lounge")).findFirst().orElseThrow();

        assertThat(lounge.select(".path").text()).isEqualTo("room /v1/rooms/lounge");
        assertThat(lounge.select(".detail").eachText()).contains("On", "Scene: Relax");
        assertThat(lounge.select("meter").attr("value")).isEqualTo("60");
        assertThat(lounge.select(".activity").text()).isEqualTo("pending");
    }

    @Test
    void aHeadRequestIsAnswered() throws Exception {
        MvcResult result = mvc.perform(head("/")).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void aServiceThatCouldNotBeReadShowsABannerAndThePageIsStill200() throws Exception {
        DevicesReads well = Reads.allWell();
        source.set(new DevicesReads(Reads.missing("timeout"), Reads.missing("timeout"), well.hueState(),
            well.hueCatalogue(), true, well.deck(), MusicHealth.NONE));

        Document document = page();

        assertThat(document.select(".banner").eachText()).containsExactly("Sonos state could not be read (timeout).",
            "Sonos names could not be read (timeout).");
        assertThat(document.select("#sonos-heading ~ .empty").text()).isEqualTo("No rooms to show.");
        assertThat(document.select("nav .dots li").first().text()).isEqualTo("Sonos Unreachable");
        assertThat(document.select("#hue-heading ~ ul.cards > li")).hasSize(3);
    }

    @Test
    void aPageWithNothingToShowSaysSoAndHasNoBanners() throws Exception {
        source.set(Reads.of("{\"resources\":{}}", "{}", "{\"resources\":{}}", "{}"));

        Document document = page();

        assertThat(document.select(".banner")).isEmpty();
        assertThat(document.select(".empty").eachText()).containsExactly("No rooms to show.",
            "No light groups to show.");
    }
}
