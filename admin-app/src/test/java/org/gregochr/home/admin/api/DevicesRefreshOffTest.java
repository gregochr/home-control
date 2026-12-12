package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.charset.StandardCharsets;

import org.gregochr.home.admin.config.AdminApplication;
import org.gregochr.home.admin.testing.StubSourceConfig;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** With {@code admin.refresh=0s} the page is rendered with no refresh meta at all. */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(classes = AdminApplication.class, properties = "admin.refresh=0s")
@AutoConfigureMockMvc
@Import(StubSourceConfig.class)
class DevicesRefreshOffTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void thePageHasNoRefreshMetaWhenTheRefreshIsOff() throws Exception {
        String html = mvc.perform(get("/")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        Document document = Jsoup.parse(html);

        assertThat(document.select("h1").text()).isEqualTo("Devices");
        assertThat(document.select("meta[http-equiv=refresh]")).isEmpty();
    }
}
