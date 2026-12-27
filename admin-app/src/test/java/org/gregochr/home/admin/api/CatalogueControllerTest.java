package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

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

/** The Favourites and scenes page through the whole web stack, against a stub source. */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Import(StubSourceConfig.class)
class CatalogueControllerTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private StubSource source;

    @AfterEach
    void putTheReadsBack() {
        source.reset();
    }

    private MvcResult result() throws Exception {
        MvcResult result = mvc.perform(get("/catalogue")).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return result;
    }

    private Document page() throws Exception {
        return Jsoup.parse(result().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void thePageIsHtmlWithItsTitleTheStylesheetAndAReloadLinkButNoRefresh() throws Exception {
        MvcResult result = result();
        Document document = Jsoup.parse(result.getResponse().getContentAsString(StandardCharsets.UTF_8));

        assertThat(MediaType.parseMediaType(result.getResponse().getContentType()))
            .isEqualTo(MediaType.parseMediaType("text/html;charset=UTF-8"));
        assertThat(document.title()).isEqualTo("Favourites and scenes - Home control admin");
        assertThat(document.select("h1").text()).isEqualTo("Favourites and scenes");
        assertThat(document.select("link[rel=stylesheet]").attr("href")).isEqualTo("/static/admin.css");
        assertThat(document.select("meta[http-equiv=refresh]")).as("a request being copied must never be lost")
            .isEmpty();
        assertThat(document.select("a:contains(Reload)").eachAttr("href")).containsExactly("/catalogue");
    }

    @Test
    void theSidebarMarksThePageCurrent() throws Exception {
        Document document = page();

        assertThat(document.select("nav a").eachAttr("href")).containsExactly("/", "/catalogue", "/music",
            "/commands", "/discovery");
        assertThat(document.select("nav a[aria-current]").eachText()).containsExactly("Favourites and scenes");
        assertThat(document.select("nav .dots li").eachText()).containsExactly("Sonos Online", "Hue Online",
            "Deck Up");
    }

    @Test
    void aFavouriteIsACardWithItsArtItsKeyAndTheRequestToCopy() throws Exception {
        Element card = page().select("#favourites-heading ~ ul.cards > li").first();

        assertThat(card.select("h3").text()).isEqualTo("Radio One Playable");
        assertThat(card.select("h3 .pill").hasClass("good")).isTrue();
        assertThat(card.select(".tile img").attr("src"))
            .isEqualTo("/art/sonos/favourites/radio_one?v=0f1e2d3c4b5a6978");
        assertThat(card.select(".tile img").attr("alt")).isEmpty();
        assertThat(card.select(".detail").text()).isEqualTo("Radio station");
        assertThat(card.select(".path code").eachText()).containsExactly("radio_one",
            "POST /v1/rooms/{room}/favourites/radio_one");
    }

    @Test
    void aSceneIsACardUnderItsGroupWithItsLevelTheActiveMarkAndTheRequestToCopy() throws Exception {
        Document document = page();

        assertThat(document.select("#scenes-heading ~ h3.group").eachText()).containsExactly("Lounge room");
        Element card = document.select("#scenes-heading ~ ul.cards > li").first();
        assertThat(card.select("h4").text()).isEqualTo("Relax Active");
        assertThat(card.select("h4 .pill").hasClass("good")).isTrue();
        assertThat(card.select(".detail").text()).isEqualTo("Level 36 %");
        assertThat(card.select(".path code").eachText()).containsExactly("lounge_relax",
            "POST /v1/scenes/lounge_relax/recall");
    }

    @Test
    void thePageHasNoButtonFormScriptOrColourSwatchOnlyText() throws Exception {
        Document document = page();

        assertThat(document.select("button, form, input, select, script, iframe, svg, [style], [onclick]")).isEmpty();
        assertThat(document.select("a[href]").eachAttr("href")).containsExactlyInAnyOrder("/", "/catalogue",
            "/commands", "/discovery", "/catalogue", "/music");
        assertThat(document.select("img").eachAttr("src")).containsExactly(
            "/art/sonos/favourites/radio_one?v=0f1e2d3c4b5a6978");
    }

    @Test
    void emptyCataloguesSayThereIsNothingToShow() throws Exception {
        source.set(Reads.of("{\"resources\":{}}", "{}", "{\"resources\":{}}", "{}"));

        Document document = page();

        assertThat(document.select(".empty").eachText()).containsExactly("No favourites to show.",
            "No scenes to show.");
    }

    @Test
    void aFailedReadIsABannerAndThePageIsStillOk() throws Exception {
        DevicesReads well = Reads.allWell();
        source.set(new DevicesReads(well.sonosState(), Reads.missing("timeout"), well.hueState(), well.hueCatalogue(),
            true, well.deck(), MusicHealth.NONE));

        Document document = page();

        assertThat(document.select(".banner").eachText()).containsExactly(
            "Sonos catalogue could not be read (timeout).");
        assertThat(document.select("#scenes-heading ~ ul.cards > li")).hasSize(1);
    }
}
