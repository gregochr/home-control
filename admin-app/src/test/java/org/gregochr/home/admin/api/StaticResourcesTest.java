package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.gregochr.home.admin.config.AdminApplication;
import org.gregochr.home.admin.testing.StubSourceConfig;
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
import org.springframework.mock.web.MockHttpServletResponse;

/** The stylesheet is served from {@code /static/} and nothing else on the classpath is. */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Import(StubSourceConfig.class)
class StaticResourcesTest {

    @Autowired
    private MockMvc mvc;

    private MockHttpServletResponse respond(String path) throws Exception {
        return mvc.perform(get(path)).andReturn().getResponse();
    }

    /** What keeps the Music page's words whole, and the other tables as they were (measured in a browser). */
    @Test
    void theMusicTablesWrapBetweenWordsAndTheOtherTablesStillBreakAnywhere() throws Exception {
        String css = respond("/static/admin.css").getContentAsString();

        assertThat(css).contains("table.list th, table.list td { overflow-wrap: normal; }",
            "table.list .breaks { overflow-wrap: anywhere; }", ".scroll { overflow-x: auto; }",
            "text-align: left; vertical-align: top; overflow-wrap: anywhere; }");
        assertThat(css.indexOf("table.list th")).isGreaterThan(css.indexOf("table.keys th, table.keys td"));
    }

    @Test
    void theStylesheetIsCssAndTheBrowserMustRevalidateIt() throws Exception {
        MockHttpServletResponse response = respond("/static/admin.css");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentType()).startsWith("text/css");
        assertThat(response.getHeaders("Cache-Control")).containsExactly("no-cache");
        assertThat(response.getContentAsString()).contains("prefers-reduced-motion").doesNotContain("http");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/admin.css", "/application.yaml", "/static/../application.yaml",
        "/static/application.yaml",
        "/templates/devices.mustache", "/static/templates/devices.mustache", "/META-INF/spring.factories",
        "/static/%2e%2e/application.yaml", "/static", "/static/"})
    void nothingElseOnTheClasspathIsServed(String path) throws Exception {
        MockHttpServletResponse response = respond(path);

        assertThat(response.getStatus()).as(path).isEqualTo(404);
        assertThat(response.getContentAsString()).doesNotContain("spring:").doesNotContain("{{");
    }
}
