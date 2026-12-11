package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletResponse;

import org.gregochr.home.admin.config.AdminApplication;
import org.gregochr.home.admin.testing.StubSourceConfig;
import org.gregochr.home.admin.view.SecurityHeaders;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Every response of the app carries the security headers, with exactly one value each: a page, a framework 404 and
 * 405, the starter's own 403 for an Origin and for a Host, and a static file.
 */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Import(StubSourceConfig.class)
class SecurityHeadersTest {

    private static final List<String> ALWAYS = List.of("Content-Security-Policy", "X-Frame-Options",
        "X-Content-Type-Options", "Referrer-Policy", "Cross-Origin-Opener-Policy", "Cross-Origin-Resource-Policy");

    @Autowired
    private MockMvc mvc;

    private HttpServletResponse respond(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private static void assertHeaders(HttpServletResponse response, String cacheControl) {
        Map<String, String> expected = SecurityHeaders.forPath("/x");
        for (String name : ALWAYS) {
            assertThat(response.getHeaders(name)).as(name).containsExactly(expected.get(name));
        }
        assertThat(response.getHeaders("Cache-Control")).as("Cache-Control").containsExactly(cacheControl);
    }

    @Test
    void thePolicyHasNoScriptSourceAndNothingFromOutside() {
        String csp = SecurityHeaders.CONTENT_SECURITY_POLICY;

        assertThat(csp).isEqualTo("default-src 'none'; style-src 'self'; img-src 'self'; base-uri 'none'; "
            + "form-action 'none'; frame-ancestors 'none'");
        assertThat(csp).doesNotContain("script-src").doesNotContain("unsafe").doesNotContain("http");
    }

    @Test
    void aPageHasEveryHeaderOnceAndIsNotCached() throws Exception {
        HttpServletResponse response = respond(get("/"));

        assertThat(response.getStatus()).isEqualTo(200);
        assertHeaders(response, "no-store");
    }

    @Test
    void aFrameworkNotFoundHasThemToo() throws Exception {
        HttpServletResponse response = respond(get("/nowhere"));

        assertThat(response.getStatus()).isEqualTo(404);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        assertHeaders(response, "no-store");
    }

    @Test
    void aFrameworkMethodNotAllowedHasThemToo() throws Exception {
        HttpServletResponse response = respond(post("/"));

        assertThat(response.getStatus()).isEqualTo(405);
        assertHeaders(response, "no-store");
    }

    @Test
    void theOriginFiltersForbiddenHasThemBecauseOurFilterRunsFirst() throws Exception {
        HttpServletResponse response = respond(post("/").header("Origin", "http://evil.example"));

        assertThat(response.getStatus()).isEqualTo(403);
        assertHeaders(response, "no-store");
    }

    @Test
    void anOriginOnAReadIsForbiddenWithThemToo() throws Exception {
        HttpServletResponse response = respond(get("/").header("Origin", "null"));

        assertThat(response.getStatus()).isEqualTo(403);
        assertHeaders(response, "no-store");
    }

    @Test
    void aHostThatIsNotAllowedIsForbiddenWithThemToo() throws Exception {
        HttpServletResponse response = respond(get("/").header("Host", "rebind.example"));

        assertThat(response.getStatus()).isEqualTo(403);
        assertHeaders(response, "no-store");
    }

    @Test
    void aStaticFileHasThemAndKeepsItsOwnCacheRule() throws Exception {
        HttpServletResponse response = respond(get("/static/admin.css"));

        assertThat(response.getStatus()).isEqualTo(200);
        assertHeaders(response, "no-cache");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/static/nothing.css", "/static/../application.yaml", "/other"})
    void aMissingFileHasThemToo(String path) throws Exception {
        HttpServletResponse response = respond(get(path));

        assertThat(response.getStatus()).isEqualTo(404);
        assertHeaders(response, "no-store");
    }

    @Test
    void theHeadersForAPathAreTheSameSixAndNoStoreExceptForStaticFiles() {
        assertThat(SecurityHeaders.forPath("/")).containsKeys(ALWAYS.toArray(String[]::new))
            .containsKey("Cache-Control").hasSize(ALWAYS.size() + 1);
        assertThat(SecurityHeaders.forPath("/static/admin.css")).containsOnlyKeys(ALWAYS.toArray(String[]::new));
        assertThat(SecurityHeaders.forPath("/")).containsEntry("X-Frame-Options", "DENY")
            .containsEntry("X-Content-Type-Options", "nosniff").containsEntry("Referrer-Policy", "no-referrer")
            .containsEntry("Cross-Origin-Opener-Policy", "same-origin")
            .containsEntry("Cross-Origin-Resource-Policy", "same-origin");
        assertThat(SecurityHeaders.forPath("/")).containsEntry("Cache-Control", "no-store");
        assertThat(SecurityHeaders.forPath("/static/admin.css")).doesNotContainKey("Cache-Control");
        assertThat(SecurityHeaders.forPath("/static/")).doesNotContainKey("Cache-Control");
        assertThat(SecurityHeaders.forPath("/staticx")).containsEntry("Cache-Control", "no-store");
        assertThat(SecurityHeaders.forPath(null)).containsEntry("Cache-Control", "no-store");
    }
}
