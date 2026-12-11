package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.charset.StandardCharsets;

import org.gregochr.home.admin.config.AdminApplication;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Names, titles and favourites a device made up print as text, never as markup, a template tag or an expression, even
 * though the services already strip control characters (STEP-8, "Testing rules").
 */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Import(StubSourceConfig.class)
class HostileTextTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private StubSource source;

    @AfterEach
    void putTheReadsBack() {
        source.reset();
    }

    private static String json(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private Document pageWithAllNames(String hostile) throws Exception {
        String sonosState = "{\"resources\":{\"rooms/lounge\":{\"reported\":{\"online\":true,\"playback\":\"PLAYING\","
            + "\"coordinator\":\"lounge\",\"members\":[\"lounge\"],\"volume\":5,\"source\":" + json(hostile)
            + ",\"favourite\":\"radio_one\",\"track\":{\"title\":" + json(hostile) + ",\"artist\":" + json(hostile)
            + "}}},\"rooms/bed1\":{\"reported\":{\"online\":true,\"streamTitle\":" + json(hostile)
            + ",\"coordinator\":\"lounge\",\"members\":[\"bed1\",\"lounge\"]}}}}";
        String sonosCatalogue = "{\"rooms\":[{\"key\":\"lounge\",\"name\":" + json(hostile)
            + "},{\"key\":\"bed1\",\"name\":" + json("b " + hostile) + "}],\"favourites\":[{\"key\":\"radio_one\","
            + "\"name\":" + json(hostile) + "}]}";
        String hueState = "{\"resources\":{\"rooms/lounge\":{\"reported\":{\"online\":true,\"on\":true,"
            + "\"brightness\":10,\"activeScene\":\"lounge_relax\"}},\"zones/bed_zone\":{\"reported\":{}}}}";
        String hueCatalogue = "{\"rooms\":[{\"key\":\"lounge\",\"name\":" + json(hostile) + "}],\"zones\":"
            + "[{\"key\":\"bed_zone\",\"name\":" + json("z " + hostile) + "}],\"scenes\":[{\"key\":\"lounge_relax\","
            + "\"name\":" + json(hostile) + "}]}";
        source.set(Reads.of(sonosState, sonosCatalogue, hueState, hueCatalogue));
        String html = mvc.perform(get("/")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return Jsoup.parse(html);
    }

    @ParameterizedTest
    @ValueSource(strings = {"<script>alert(1)</script>", "\"><img src=x onerror=alert(1)>", "{{x}}", "{{{x}}}",
        "${x}", "<style>*{display:none}</style>", "</main><h1>pwned</h1>", "&lt;b&gt;", "javascript:alert(1)",
        "' onmouseover='x()", "{{#rooms}}{{roomName}}{{/rooms}}", "{{>head}}"})
    void hostileTextIsPrintedAsTextOnEveryPlaceItAppears(String hostile) throws Exception {
        Document document = pageWithAllNames(hostile);

        assertThat(document.select("script, img, style, iframe, svg, form, a[href^=javascript]")).isEmpty();
        assertThat(document.select("h1").eachText()).as("no injected heading").containsExactly("Devices");
        assertThat(document.select("[onerror], [onmouseover], [onclick]")).isEmpty();
        // The text is shown, escaped: the room card's heading holds it verbatim, tags and all.
        assertThat(document.select("#sonos-heading ~ ul.cards h3").first().text()).contains(hostile.strip());
        assertThat(document.select(".track").eachText()).contains(hostile.strip() + " – " + hostile.strip());
        assertThat(document.select(".detail").eachText()).contains("Source: " + hostile.strip());
        assertThat(document.select("#hue-heading ~ ul.cards .detail").eachText()).contains("Scene: " + hostile.strip());
    }

    @Test
    void theRawResponseNeverHoldsAnUnescapedAngleBracketFromAName() throws Exception {
        pageWithAllNames("<b>x</b>");

        String html = mvc.perform(get("/")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(html).contains("&lt;b&gt;x&lt;/b&gt;").doesNotContain("<b>x</b>");
    }

    @Test
    void aTemplateTagInANameIsNotEvaluated() throws Exception {
        Document document = pageWithAllNames("{{stats}}");

        assertThat(document.select(".stats li")).hasSize(4);
        assertThat(document.select("#sonos-heading ~ ul.cards h3").first().text()).contains("{{stats}}");
    }
}
