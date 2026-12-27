package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;

import java.net.URI;
import java.nio.charset.StandardCharsets;

import org.gregochr.home.admin.config.AdminApplication;
import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.MusicStatusReads;
import org.gregochr.home.admin.read.ServiceCommands;
import org.gregochr.home.admin.testing.Bodies;
import org.gregochr.home.admin.testing.Reads;
import org.gregochr.home.admin.testing.StubSource;
import org.gregochr.home.admin.testing.StubSourceConfig;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The Commands page through the whole web stack, against a stub source. */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Import(StubSourceConfig.class)
class CommandsControllerTest {

    private static final String OUTCOMES = "table:has(caption:contains(Recent outcomes)) ";

    private static final String A1 = "00000000-0000-4000-8000-0000000000a1";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private StubSource source;

    @AfterEach
    void putTheReadsBack() {
        source.reset();
    }

    private MvcResult perform(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn();
    }

    private static Document parse(MvcResult result) throws Exception {
        return Jsoup.parse(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private Document page(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = perform(request);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return parse(result);
    }

    @Test
    void theCommandsPageIsHtmlWithTheTitleAndTheStylesheet() throws Exception {
        MvcResult result = perform(get("/commands"));

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getContentType()).startsWith("text/html");
        Document document = parse(result);
        assertThat(document.title()).isEqualTo("Commands - Home control admin");
        assertThat(document.select("link[rel=stylesheet]").attr("href")).isEqualTo("/static/admin.css");
        assertThat(document.select("h1").text()).isEqualTo("Commands");
        assertThat(document.selectFirst("meta[http-equiv=refresh]").attr("content")).isEqualTo("15");
    }

    @Test
    void theSidebarMarksCommandsAsTheCurrentPage() throws Exception {
        Document document = page(get("/commands"));

        assertThat(document.select("nav a").eachAttr("href")).containsExactly("/", "/catalogue", "/music",
            "/commands", "/discovery");
        assertThat(document.select("nav a[aria-current]").eachText()).containsExactly("Commands");
    }

    @Test
    void thereIsOneSectionForEachServiceHueFirstEachWithItsOwnTable() throws Exception {
        Document document = page(get("/commands"));

        assertThat(document.select("main > section[aria-labelledby$=-commands] > h2").eachText())
            .containsExactly("Hue", "Sonos");
        Element sonos = document.selectFirst("section[aria-labelledby=sonos-commands]");
        Element outcomes = sonos.selectFirst("table:has(caption:contains(Recent outcomes))");
        assertThat(outcomes.select("tbody tr")).hasSize(3);
        Element first = outcomes.selectFirst("tbody tr");
        assertThat(first.select("td").eachText()).containsExactly("2026-12-12T10:00:03Z", "deck", "rooms/lounge",
            "play", "failed", "device-offline (connect-refused)", "details");
        assertThat(outcomes.select("thead th").eachText()).containsExactly("Time", "Client", "Resource", "Command",
            "Status", "Problem", "Details");
        assertThat(first.select("td span.pill").attr("class")).isEqualTo("pill bad");
    }

    @Test
    void theFilterLinksAreBuiltInJavaAndKeepTheOtherFilters() throws Exception {
        Document document = page(get("/commands").param("status", "failed").param("client", "deck"));

        Element filters = document.selectFirst(".filters");
        assertThat(filters.select("a").stream().map(link -> link.attr("href")).toList()).contains(
            "/commands?status=failed&client=deck", "/commands?service=hue&status=failed&client=deck",
            "/commands?client=deck", "/commands?status=merged&client=deck", "/commands?status=failed");
        assertThat(filters.select("a[aria-current]").eachText()).containsExactly("All services", "failed");
        assertThat(filters.text()).contains("client: deck remove");
    }

    @Test
    void theRowLinksFilterByTheirClientAndOpenTheirDetail() throws Exception {
        Document document = page(get("/commands").param("service", "sonos"));

        Element first = document.selectFirst("section[aria-labelledby=sonos-commands] " + OUTCOMES + "tbody tr");
        assertThat(first.select("td a").eachAttr("href")).containsExactly(
            "/commands?service=sonos&client=deck", "/commands?service=sonos&resource=rooms%2Flounge",
            "/commands?service=sonos&id=" + A1);
    }

    @Test
    void theFiltersPassedInTheQueryReachTheSource() throws Exception {
        page(get("/commands").param("service", "hue").param("status", "failed").param("client", "deck")
            .param("resource", "rooms/lounge").param("id", A1));

        assertThat(source.lastQuery()).isEqualTo(new CommandsQuery("hue", "failed", "deck", "rooms/lounge", A1));
    }

    @Test
    void aPageWithNoFiltersAsksForNone() throws Exception {
        page(get("/commands"));

        assertThat(source.lastQuery()).isEqualTo(CommandsQuery.NONE);
    }

    @Test
    void pendingResourcesAreListedBeforeTheOutcomes() throws Exception {
        Document document = page(get("/commands"));

        Element sonos = document.selectFirst("section[aria-labelledby=sonos-commands]");
        assertThat(sonos.select("h3").eachText()).containsExactly("Pending");
        assertThat(sonos.select("table").first().select("tbody td").eachText()).containsExactly("rooms/lounge",
            "00000000-0000-4000-8000-0000000000c1");
        assertThat(sonos.select("table").first().select("a").attr("href"))
            .isEqualTo("/commands?service=sonos&id=00000000-0000-4000-8000-0000000000c1");
    }

    @Test
    void theHealthCardsAreOnThePage() throws Exception {
        Document document = page(get("/commands"));

        assertThat(document.select("#health-heading ~ ul.cards h3").eachText()).containsExactly("Hue Up", "Sonos Up",
            "Deck Up");
        Element sonos = document.select("#health-heading ~ ul.cards li").get(1);
        assertThat(sonos.select("dt").eachText()).containsExactly("Health", "Health read", "State read", "Online",
            "Players found", "Discovery", "Events silent", "API disabled", "Unresolved");
        assertThat(sonos.select("dd").eachText()).containsExactly("UP", "ok", "ok", "Yes", "3", "ssdp", "Yes", "No",
            "2");
    }

    @Test
    void theDetailPanelShowsTheOutcomeAndLinksTheSurvivor() throws Exception {
        source.setCommands(query -> Reads.commands(query,
            Reads.sonosCommands(Bodies.SONOS_COMMANDS, Bodies.SONOS_STATE_WITH_STATUS),
            Reads.hueCommands(Bodies.HUE_COMMANDS, Bodies.HUE_STATE_WITH_STATUS), Reads.outcome(
                "{\"commandId\":\"00000000-0000-4000-8000-0000000000a2\",\"command\":\"volume-up\","
                    + "\"status\":\"merged\",\"intoCommandId\":\"00000000-0000-4000-8000-0000000000a3\","
                    + "\"clientId\":\"deck\",\"finishedAt\":\"2026-12-12T09:59:02Z\"}")));

        Document document = page(get("/commands").param("service", "sonos").param("id",
            "00000000-0000-4000-8000-0000000000a2"));

        Element panel = document.selectFirst("section.panel");
        assertThat(panel.select("h2").text()).isEqualTo("Sonos command");
        assertThat(panel.select("dt").eachText()).containsExactly("Command id", "Status", "Command", "Client",
            "Finished at", "Merged into");
        assertThat(panel.select("dd a").attr("href"))
            .isEqualTo("/commands?service=sonos&id=00000000-0000-4000-8000-0000000000a3");
        assertThat(panel.select("a").last().attr("href")).isEqualTo("/commands?service=sonos");
        assertThat(panel.select("a").last().text()).isEqualTo("Close");
        assertThat(document.select("section[aria-labelledby=hue-commands]")).isEmpty();
    }

    @Test
    void aCommandTheServiceDoesNotKnowSaysOutcomesAreKeptTenMinutes() throws Exception {
        source.setCommands(query -> Reads.commands(query,
            Reads.sonosCommands(Bodies.SONOS_COMMANDS, Bodies.SONOS_STATE_WITH_STATUS),
            Reads.hueCommands(Bodies.HUE_COMMANDS, Bodies.HUE_STATE_WITH_STATUS), Reads.missing("status 404")));

        Document document = page(get("/commands").param("service", "hue").param("id", A1));

        assertThat(document.select("section.panel .empty").text())
            .isEqualTo("not found: outcomes are kept for 10 minutes");
        assertThat(document.select("section.panel dt")).isEmpty();
    }

    @Test
    void aServiceThatCouldNotBeReadShowsABannerAndThePageIsStill200() throws Exception {
        source.setCommands(query -> new CommandsReads(query,
            new ServiceCommands<>(Reads.missing("timeout"), Reads.missing("timeout"),
                Reads.missing("timeout"), Reads.missing("timeout")),
            Reads.hueCommands(Bodies.HUE_COMMANDS, Bodies.HUE_STATE_WITH_STATUS), true, Reads.missing("timeout"),
            Reads.missing("not read"), MusicStatusReads.NONE));

        Document document = page(get("/commands"));

        assertThat(document.select(".banner").eachText()).containsExactly("Sonos commands could not be read (timeout).",
            "Sonos state could not be read (timeout).");
        assertThat(document.select("section[aria-labelledby=sonos-commands] .empty").text())
            .isEqualTo("No outcomes to show.");
        assertThat(document.select("nav .dots li").eachText()).containsExactly("Sonos Unreachable", "Hue Offline",
            "Deck Unreachable");
        assertThat(document.select("#health-heading ~ ul.cards h3").eachText()).containsExactly("Hue Up",
            "Sonos Unreachable", "Deck Unreachable");
    }

    @Test
    void aHeadRequestIsAnswered() throws Exception {
        assertThat(perform(head("/commands")).getResponse().getStatus()).isEqualTo(200);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        status|<script>alert(1)</script>
        status|queued
        status|FAILED
        client|Bad Client
        client|<img src=x>
        client|{{x}}
        resource|../etc/passwd
        resource|rooms
        resource|rooms/lounge/extra
        service|deck
        service|<b>x</b>
        service|HUE
        """)
    void anInvalidFilterIsThe400PageWhichEchoesNothing(String name, String value) throws Exception {
        MvcResult result = perform(get("/commands").param(name, value));

        assertBadRequest(result, value);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        hue|00000000-0000-4000-8000-0000000000A1
        hue|not-an-id
        hue|<script>alert(1)</script>
        sonos|00000000-0000-4000-8000-0000000000a1x
        |00000000-0000-4000-8000-0000000000a1
        """)
    void anInvalidIdOrAnIdWithoutAServiceIsThe400PageWhichEchoesNothing(String service, String id) throws Exception {
        MockHttpServletRequestBuilder request = get("/commands").param("id", id);
        if (service != null) {
            request.param("service", service);
        }

        assertBadRequest(perform(request), id);
    }

    /** What a template would print for the value if it escaped it, so an escaped echo is caught too. */
    private static String escaped(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private void assertBadRequest(MvcResult result, String value) throws Exception {
        String html = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
        assertThat(result.getResponse().getContentType()).startsWith("text/html");
        assertThat(html).doesNotContain(value).doesNotContain(escaped(value)).doesNotContain("00000000-0000-4000");
        Document document = Jsoup.parse(html);
        assertThat(document.title()).isEqualTo("Bad request - Home control admin");
        assertThat(document.select("h1").eachText()).containsExactly("Bad request");
        assertThat(document.select("meta[http-equiv=refresh]")).isEmpty();
        assertThat(document.select("section")).isEmpty();
        assertThat(source.lastQuery()).as("no service was read").isNull();
    }

    @Test
    void aRepeatedParameterIsInvalidToo() throws Exception {
        MvcResult result = perform(get("/commands").param("status", "failed", "merged"));

        assertThat(result.getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void anEmptyParameterIsAsIfItWereNotGiven() throws Exception {
        page(get("/commands").param("status", "").param("service", ""));

        assertThat(source.lastQuery()).isEqualTo(CommandsQuery.NONE);
    }

    @Test
    void anUnknownParameterIsIgnored() throws Exception {
        page(get("/commands").param("limit", "5").param("x", "<script>"));

        assertThat(source.lastQuery()).isEqualTo(CommandsQuery.NONE);
    }

    @Test
    void aRawPercentEncodedQueryIsDecodedBeforeItIsValidated() throws Exception {
        page(get(URI.create("/commands?resource=rooms%2Flounge&client=deck")));

        assertThat(source.lastQuery()).isEqualTo(new CommandsQuery("", "", "deck", "rooms/lounge", ""));
    }

    @Test
    void aDoubleEncodedSlashIsNotASlashAndIsRefused() throws Exception {
        MvcResult result = perform(get(URI.create("/commands?resource=rooms%252Flounge")));

        assertBadRequest(result, "rooms%252Flounge");
    }

    @Test
    void anEncodedMarkupValueIsRefusedAndNotEchoed() throws Exception {
        MvcResult result = perform(get(URI.create("/commands?client=%3Cscript%3Ealert(1)%3C%2Fscript%3E")));

        assertBadRequest(result, "<script>");
    }
}
