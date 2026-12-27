package org.gregochr.home.platform.web.problem;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.RequestDispatcher;

import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Every error is RFC 9457 problem JSON with one of our {@code urn:} types, and never carries a trace. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class)
@AutoConfigureMockMvc
@Import(ManualTime.class)
class ProblemJsonTest {

    private static final String PROBLEM_JSON = "application/problem+json";

    @Autowired
    private MockMvc mvc;

    private static String type(String slug) {
        return "urn:home-control:problem:" + slug;
    }

    @ParameterizedTest
    @EnumSource(ProblemType.class)
    void everyTypeIsWrittenWithItsStatusItsUriAndAProblemContentType(ProblemType type) throws Exception {
        MvcResult result = mvc.perform(get("/v1/probe/problem/" + type.name()))
            .andExpect(status().is(type.status()))
            .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value(type(type.slug())))
            .andExpect(jsonPath("$.title").value("Probe " + type.slug()))
            .andExpect(jsonPath("$.status").value(type.status()))
            .andExpect(jsonPath("$.detail").value("Raised by the probe"))
            .andExpect(jsonPath("$.probe").value("yes"))
            .andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain("trace", "exception", "timestamp");
    }

    @ParameterizedTest
    @EnumSource(ProblemType.class)
    void retryAfterIsOnlyOnTooManyRequestsAndServiceUnavailable(ProblemType type) throws Exception {
        MvcResult result = mvc.perform(get("/v1/probe/problem/" + type.name())).andReturn();
        String expected = switch (type) {
            case QUEUE_FULL, RATE_LIMITED -> "1";
            case DEVICE_OFFLINE, SOURCE_UNAVAILABLE, API_DISABLED, BUSY, SHUTTING_DOWN, SUBSCRIBER_LIMIT -> "5";
            default -> null;
        };
        assertThat(result.getResponse().getHeader("Retry-After")).isEqualTo(expected);
    }

    @Test
    void anUnknownPathIsAProblemNotFound() throws Exception {
        mvc.perform(get("/v1/nothing-here")).andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value(type("not-found")))
            .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void aWrongMethodIs405WithTheAllowedMethodsKept() throws Exception {
        mvc.perform(delete("/v1/state")).andExpect(status().isMethodNotAllowed())
            .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value(type("method-not-allowed")))
            .andExpect(header().string("Allow", "GET"));
    }

    @Test
    void anAcceptHeaderNothingSatisfiesIs406() throws Exception {
        mvc.perform(get("/v1/state").accept(MediaType.APPLICATION_XML)).andExpect(status().isNotAcceptable())
            .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value(type("not-acceptable")));
    }

    @Test
    void aBodyInAnUnsupportedMediaTypeIs415() throws Exception {
        mvc.perform(post("/v1/lamps/desk/brighten").contentType(MediaType.TEXT_PLAIN).content("lots"))
            .andExpect(status().isUnsupportedMediaType())
            .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value(type("unsupported-media-type")));
    }

    @Test
    void aBodyThatIsNotJsonIsInvalidRequest() throws Exception {
        mvc.perform(post("/v1/lamps/desk/brighten").contentType(MediaType.APPLICATION_JSON).content("{"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value(type("invalid-request")));
    }

    @Test
    void aMalformedCommandIdIsNotFound() throws Exception {
        mvc.perform(get("/v1/commands/not-a-uuid")).andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value(type("not-found")))
            .andExpect(jsonPath("$.title").value("Unknown command"));
    }

    @Test
    void anUnknownCommandIdIsNotFoundToo() throws Exception {
        mvc.perform(get("/v1/commands/00000000-0000-0000-0000-00000000dead")).andExpect(status().isNotFound())
            .andExpect(jsonPath("$.type").value(type("not-found")));
    }

    @Test
    void anUnknownLampIsUnknownResource() throws Exception {
        mvc.perform(post("/v1/lamps/attic/on")).andExpect(status().isNotFound())
            .andExpect(jsonPath("$.type").value(type("unknown-resource")));
        mvc.perform(post("/v1/lamps/Not_A_Key/on")).andExpect(status().isNotFound())
            .andExpect(jsonPath("$.type").value(type("unknown-resource")));
    }

    @Test
    void anUnexpectedFailureIs500WithNeitherMessageNorTrace() throws Exception {
        MvcResult result = mvc.perform(get("/v1/probe/boom")).andExpect(status().isInternalServerError())
            .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value(type("internal")))
            .andExpect(jsonPath("$.detail").value("The request failed unexpectedly"))
            .andReturn();
        assertThat(result.getResponse().getContentAsString())
            .doesNotContain("secret", "IllegalStateException", "trace", "at org.");
    }

    @Test
    void theErrorPathRendersTheContainersStatusAsAProblem() throws Exception {
        mvc.perform(get("/error").requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 400))
            .andExpect(status().isBadRequest()).andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value(type("invalid-request")));
        mvc.perform(get("/error").requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 503))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.type").value(type("shutting-down")));
        mvc.perform(get("/error").requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 500))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.type").value(type("internal")));
    }

    @Test
    void anOverflowThatEscapedAFilterIs413EvenThoughTheContainerSaid500() throws Exception {
        Exception escaped = new IllegalStateException("wrapped", new BodyLimitExceededException(16384));
        mvc.perform(get("/error").requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 500)
            .requestAttr(RequestDispatcher.ERROR_EXCEPTION, escaped))
            .andExpect(status().isContentTooLarge()).andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value(type("payload-too-large")))
            .andExpect(jsonPath("$.status").value(413));
    }

    @Test
    void anOrdinaryExceptionOnTheErrorPathKeepsTheContainersStatus() throws Exception {
        mvc.perform(get("/error").requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 500)
            .requestAttr(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("secret")))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.type").value(type("internal")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"})
    void theErrorPathAnswersEveryMethodTheContainerKeeps(String method) throws Exception {
        mvc.perform(request(HttpMethod.valueOf(method), "/error")
            .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 400))
            .andExpect(status().isBadRequest()).andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value(type("invalid-request")));
    }

    @Test
    void theErrorPathWithoutAContainerStatusIsNotFound() throws Exception {
        mvc.perform(get("/error")).andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value(type("not-found")))
            .andExpect(jsonPath("$.timestamp").doesNotExist());
    }
}
