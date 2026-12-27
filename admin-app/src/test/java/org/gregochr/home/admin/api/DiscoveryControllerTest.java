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

/** The Discovery page through the whole web stack, against a stub source. */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Import(StubSourceConfig.class)
class DiscoveryControllerTest {

    private static final String NO_STATE = "{\"resources\":{}}";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private StubSource source;

    @AfterEach
    void putTheReadsBack() {
        source.reset();
    }

    private Document page() throws Exception {
        MvcResult result = mvc.perform(get("/discovery")).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return Jsoup.parse(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static Element section(Document document, String id) {
        return document.selectFirst("section:has(h2#" + id + ")");
    }

    @Test
    void theDiscoveryPageIsHtmlWithTheTitleAndTheStylesheet() throws Exception {
        MvcResult result = mvc.perform(get("/discovery")).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(MediaType.parseMediaType(result.getResponse().getContentType()))
            .isEqualTo(MediaType.parseMediaType("text/html;charset=UTF-8"));
        Document document = Jsoup.parse(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(document.title()).isEqualTo("Discovery - Home control admin");
        assertThat(document.select("link[rel=stylesheet]").attr("href")).isEqualTo("/static/admin.css");
        assertThat(document.select("h1").text()).isEqualTo("Discovery and keys");
        assertThat(document.select("html").attr("lang")).isEqualTo("en");
    }

    @Test
    void thePageNeverReloadsItselfButHasAReloadLink() throws Exception {
        Document document = page();

        assertThat(document.select("meta[http-equiv=refresh]")).isEmpty();
        assertThat(document.select(".intro a").text()).isEqualTo("Reload");
        assertThat(document.select(".intro a").attr("href")).isEqualTo("/discovery");
    }

    @Test
    void theSidebarMarksDiscoveryAsTheCurrentPage() throws Exception {
        Document document = page();

        assertThat(document.select("nav a").eachAttr("href")).containsExactly("/", "/catalogue", "/music",
            "/commands", "/discovery");
        assertThat(document.select("nav a[aria-current=page]").text()).isEqualTo("Discovery");
        assertThat(document.select("nav .dots li").eachText()).containsExactly("Sonos Online", "Hue Online",
            "Deck Up");
    }

    @Test
    void theStatsAreTheThreeCounts() throws Exception {
        assertThat(page().select(".stats li").eachText()).containsExactly("3 Pinned", "4 Derived", "0 Unresolved");
    }

    @Test
    void eachServiceHasATableWithTheSixColumns() throws Exception {
        Document document = page();

        assertThat(document.select("section h2").eachText()).containsExactly("Sonos", "Hue");
        assertThat(section(document, "sonos-discovery").select("th").eachText()).containsExactly("Kind",
            "Name on the device", "Key in use", "Hashed id", "How it is held", "YAML to copy");
        assertThat(section(document, "sonos-discovery").select("tbody tr")).hasSize(3);
        assertThat(section(document, "hue-discovery").select("tbody tr")).hasSize(4);
    }

    @Test
    void aRowHasItsCellsItsPillAndItsLine() throws Exception {
        Element bedroom = section(page(), "sonos-discovery").select("tbody tr").stream()
            .filter(row -> row.select("td").get(2).text().equals("bed1")).findFirst().orElseThrow();

        assertThat(bedroom.select("td").eachText().subList(0, 4)).containsExactly("rooms", "Bedroom", "bed1",
            "fedcba9876543210");
        assertThat(bedroom.select(".pill").text()).isEqualTo("Pinned");
        assertThat(bedroom.select(".pill").hasClass("good")).isTrue();
        assertThat(bedroom.select(".why").text()).isEqualTo("Held by a pin on its id, so a rename keeps it.");
        assertThat(bedroom.select(".path").text()).isEqualTo("Under sonos.pins.rooms:");
        assertThat(bedroom.select("code.yaml").text()).isEqualTo("\"bed1\": \"fedcba9876543210\"");
    }

    @Test
    void theIntroSaysNothingElseIsRemovedOnlyWhenNothingWasLeftOut() throws Exception {
        String intro = section(page(), "hue-discovery").select("p.detail").first().text();
        assertThat(intro).endsWith("Replacing the block removes no other pin.").doesNotContain("except");

        source.set(Reads.of(NO_STATE, "{\"rooms\":[{\"key\":\"lounge\"}]}", NO_STATE, "{}"));
        Element sonos = section(page(), "sonos-discovery");

        assertThat(sonos.select("p.detail").first().text())
            .endsWith("Replacing the block removes no other pin, except the entries the note below lists.");
        assertThat(sonos.select("p.banner").text()).contains("1 entry was left out of this block");
    }

    @Test
    void aSceneWhoseGroupIsGoneIsLeftOutAndNamedBecauseItsPinIsHidden() throws Exception {
        String catalogue = "{\"scenes\":[],\"unresolved\":[{\"kind\":\"scenes\",\"id\":\"00112233445566ff\","
            + "\"reason\":\"no-group\"}]}";
        source.set(Reads.of(NO_STATE, "{}", NO_STATE, catalogue));

        Element hue = section(page(), "hue-discovery");

        assertThat(hue.select("p.detail").first().text())
            .endsWith("Replacing the block removes no other pin, except the entries the note below lists.");
        assertThat(hue.select("p.banner").text()).isEqualTo("1 entry was left out of this block, because the "
            + "service gave no key for it: scenes 00112233445566ff (no-group): if config.yaml pins this one, "
            + "keep that line by hand; this page cannot see its key.");
    }

    @Test
    void everyEntryTheBlockCannotWriteIsCountedAndNamedButSettingsAreNot() throws Exception {
        String catalogue = "{\"unresolved\":[{\"kind\":\"scenes\",\"id\":\"00112233445566ff\",\"reason\":\"no-group\"},"
            + "{\"kind\":\"lights\",\"id\":\"0123456789abcdef\",\"reason\":\"odd\"},"
            + "{\"kind\":\"gadgets\",\"id\":\"fedcba9876543210\",\"reason\":\"collision\"},"
            + "{\"kind\":\"household\",\"reason\":\"ambiguous\"},"
            + "{\"kind\":\"max-volume-per-room\",\"reason\":\"no-room\",\"key\":\"attic\"},"
            + "{\"kind\":\"default-coordinator\",\"reason\":\"no-room\"}]}";
        source.set(Reads.of(NO_STATE, "{}", NO_STATE, catalogue));
        Element sonosBefore = section(page(), "sonos-discovery");
        assertThat(sonosBefore.select("p.banner")).isEmpty();

        source.set(Reads.of(NO_STATE, catalogue, NO_STATE, catalogue));
        Element sonos = section(page(), "sonos-discovery");
        Element hue = section(page(), "hue-discovery");

        assertThat(hue.select("p.banner").text()).startsWith("3 entries were left out of this block, because")
            .contains("scenes 00112233445566ff (no-group)", "lights 0123456789abcdef (odd)",
                "gadgets fedcba9876543210 (collision)")
            .doesNotContain("household", "max-volume-per-room", "default-coordinator");
        assertThat(sonos.select("p.banner").text()).startsWith("3 entries were left out of this block, because");
    }

    @Test
    void theWholeBlockIsInAPreWithItsInstruction() throws Exception {
        Element hue = section(page(), "hue-discovery");

        assertThat(hue.select("h3").first().text()).isEqualTo("All of Hue's keys, as they are now");
        assertThat(hue.select("p.detail").first().text()).contains("Replace the pins: block under hue: with this one")
            .contains("two pins: keys stop the service from starting").doesNotContain("keeps only one");
        assertThat(hue.select("pre.yaml").first().wholeText()).isEqualTo("""
              pins:
                rooms:
                  "lounge": "0123456789abcdef"  # Lounge
                zones:
                  "bed_zone": "fedcba9876543210"  # Bed zone
                scenes:
                  "lounge_relax": "00112233445566ff"  # Relax
                lights:
                  "lounge_lamp": "ffeeddccbbaa9988"  # Lounge lamp
            """);
    }

    @Test
    void anUnresolvedRowShowsItsReasonItsFixAndItsChooseLine() throws Exception {
        String catalogue = "{\"rooms\":[{\"key\":\"lounge\",\"id\":\"0123456789abcdef\",\"name\":\"Lounge\","
            + "\"pinned\":false}],\"unresolved\":[{\"kind\":\"rooms\",\"id\":\"fedcba9876543210\","
            + "\"reason\":\"collision\"},{\"kind\":\"rooms\",\"id\":\"00112233445566ff\",\"reason\":\"collision\"}]}";
        source.set(Reads.of(NO_STATE, catalogue, NO_STATE, "{}"));

        Element row = section(page(), "sonos-discovery").select("tbody tr").get(1);

        assertThat(row.select(".pill").text()).isEqualTo("Unresolved");
        assertThat(row.select(".pill").hasClass("bad")).isTrue();
        assertThat(row.select(".why").text()).isEqualTo("Two devices make the same key from their names, so neither "
            + "has one.");
        assertThat(row.select(".fix").text()).isEqualTo("Pin each of them to a key of your own.");
        assertThat(row.select("code.yaml").text()).isEqualTo("# choose_a_key: \"fedcba9876543210\"");
        assertThat(page().select(".stats li").eachText()).contains("2 Unresolved");
    }

    @Test
    void severalHouseholdsAreListedWithTheirLines() throws Exception {
        String catalogue = "{\"households\":[{\"id\":\"00112233445566ff\",\"players\":3,\"chosen\":true},"
            + "{\"id\":\"ffeeddccbbaa9988\"}]}";
        source.set(Reads.of(NO_STATE, catalogue, NO_STATE, "{}"));

        Element sonos = section(page(), "sonos-discovery");

        assertThat(sonos.select("h3").eachText()).contains("Several households were found");
        assertThat(sonos.select(".households li").eachText()).containsExactly(
            "00112233445566ff, players: 3, followed now household: \"00112233445566ff\"",
            "ffeeddccbbaa9988 household: \"ffeeddccbbaa9988\"");
    }

    @Test
    void aServiceThatCouldNotBeReadShowsABannerAndThePageIsStill200() throws Exception {
        DevicesReads well = Reads.allWell();
        source.set(new DevicesReads(well.sonosState(), Reads.missing("status 503"), well.hueState(),
            well.hueCatalogue(), true, well.deck(), MusicHealth.NONE));

        Document document = page();

        assertThat(document.select(".banner").eachText()).containsExactly(
            "Sonos catalogue could not be read (status 503).");
        assertThat(document.select("section h2").eachText()).containsExactly("Hue");
    }

    @Test
    void aCatalogueWithNothingSaysSoAndOffersNoBlock() throws Exception {
        source.set(Reads.of(NO_STATE, "{}", NO_STATE, "{}"));

        Document document = page();

        assertThat(document.select(".empty").eachText()).containsExactly("Nothing discovered yet.",
            "Nothing discovered yet.");
        assertThat(document.select("table, pre")).isEmpty();
    }

    @Test
    void theYamlNoteAppearsWhenAnEntryCouldNotBeWritten() throws Exception {
        source.set(Reads.of(NO_STATE, "{\"rooms\":[{\"key\":\"lounge\"}]}", NO_STATE, "{}"));

        Element sonos = section(page(), "sonos-discovery");

        assertThat(sonos.select(".banner").text()).startsWith("1 entry was left out of this block");
    }

    @Test
    void aHeadRequestIsAnswered() throws Exception {
        MvcResult result = mvc.perform(head("/discovery")).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
    }
}
