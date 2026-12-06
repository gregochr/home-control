package org.gregochr.home.platform.web.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.util.Locale;

import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The Origin gate: any Origin header is refused, and no CORS header is ever sent. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class)
@AutoConfigureMockMvc
@Import(ManualTime.class)
class OriginFilterTest {

    @Autowired
    private MockMvc mvc;

    private void assertForbidden(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mvc.perform(request).andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.type").value("urn:home-control:problem:forbidden-origin"))
            .andExpect(jsonPath("$.status").value(403)).andReturn();
        assertThat(result.getResponse().getHeaderNames())
            .noneMatch(name -> name.toLowerCase(Locale.ROOT).startsWith("access-control-"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://evil.example", "http://192.168.1.5:8782", "null", ""})
    void anyOriginOnAGetIsForbidden(String origin) throws Exception {
        assertForbidden(get("/v1/state").header("Origin", origin));
    }

    @Test
    void anOriginOnAPostIsForbiddenAndNothingIsEnqueued() throws Exception {
        assertForbidden(post("/v1/lamps/desk/on").header("Origin", "https://evil.example")
            .header("X-Client-Id", "origin_probe"));
        mvc.perform(get("/v1/commands").param("client", "origin_probe")).andExpect(status().isOk())
            .andExpect(jsonPath("$.commands").isEmpty());
    }

    @Test
    void aPreflightIsForbiddenWithoutCorsHeaders() throws Exception {
        assertForbidden(options("/v1/lamps/desk/on").header("Origin", "https://evil.example")
            .header("Access-Control-Request-Method", "POST"));
    }

    @Test
    void theHealthEndpointIgnoresOrigin() throws Exception {
        mvc.perform(get("/actuator/health").header("Origin", "https://evil.example")).andExpect(status().isOk());
    }

    @Test
    void theProbesIgnoreOrigin() throws Exception {
        mvc.perform(get("/actuator/health/liveness").header("Origin", "x")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/readiness").header("Origin", "x")).andExpect(status().isOk());
    }

    @Test
    void otherActuatorPathsAreNotExempt() throws Exception {
        assertForbidden(get("/actuator").header("Origin", "x"));
        assertForbidden(get("/actuator/info").header("Origin", "x"));
    }

    @Test
    void deeperHealthPathsAreNotExempt() throws Exception {
        assertForbidden(get("/actuator/health/liveness/extra").header("Origin", "x"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/%68ealth", "/actuator/health/", "/v1/../actuator/health",
        "/actuator/./health", "/actuator//health", "/actuator/health/%6Civeness", "/actuator/health;x=1",
        "/ACTUATOR/health"})
    void anEncodedOrDotSegmentSpellingOfHealthIsNotExempt(String path) throws Exception {
        assertForbidden(get(URI.create(path)).header("Origin", "https://evil.example"));
        assertForbidden(get(URI.create(path)).header("Host", "evil.example"));
    }

    @Test
    void aSimilarlyNamedPathIsNotExempt() throws Exception {
        assertForbidden(get("/actuator/healthz").header("Origin", "x"));
    }
}
