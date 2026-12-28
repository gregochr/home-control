package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.gregochr.home.admin.config.AdminApplication;
import org.gregochr.home.admin.read.MusicData;
import org.gregochr.home.admin.read.MusicHealth;
import org.gregochr.home.admin.read.MusicLibrary;
import org.gregochr.home.admin.read.MusicPageReads;
import org.gregochr.home.admin.read.MusicProblem;
import org.gregochr.home.admin.read.MusicStation;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The stations on the Music page, through the whole web stack, against a stub source. */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Import(StubSourceConfig.class)
class MusicStationsPageTest {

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

    @Test
    void aStationsLinesComeWithWhereToPasteThemAndAWarningWhenTheListWasNotRead() throws Exception {
        String name = "<b>\"x\"</b>";
        source.setMusic(query -> new MusicPageReads(query, Reads.sonosState(Bodies.SONOS_STATE),
            Reads.hueState(Bodies.HUE_STATE), false, Reads.missing("not configured"),
            new MusicHealth(true, Reads.missing("connect")),
            new MusicData(new Read.Got<>(new MusicLibrary("stale",
                    List.of(new MusicProblem(7, "calm", "repeated-key")))), Reads.missing("connect"),
                Reads.missing("not read"), new Read.Got<>(List.of(new MusicStation("global_svc_901", name))))));

        Document document = page(get("/music"));

        assertThat(document.select("section[aria-labelledby=stations-heading] p.path").text())
            .contains("entries: {}", "take the braces off", "Check that the key is not already there");
        assertThat(document.select("section[aria-labelledby=stations-heading] .banner").text())
            .contains("may already be in use");
        assertThat(document.select("section[aria-labelledby=stations-heading] h3").text()).isEqualTo(name);
        assertThat(document.select("main b")).isEmpty();
        assertThat(document.select("table tbody tr td").eachText())
            .containsExactly("Line 7", "calm", "A name is written twice.");
    }
}
