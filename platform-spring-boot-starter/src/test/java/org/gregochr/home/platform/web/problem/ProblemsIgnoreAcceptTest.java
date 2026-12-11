package org.gregochr.home.platform.web.problem;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.gregochr.home.platform.core.problem.ProblemType;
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

/**
 * A caller that asked for an image (the art endpoints) must still get a problem as {@code application/problem+json}
 * whatever else it went wrong with: the problem's content type never depends on the {@code Accept} header (D27).
 */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class)
@AutoConfigureMockMvc
@Import(ManualTime.class)
class ProblemsIgnoreAcceptTest {

    private static final String PROBLEM_JSON = "application/problem+json";

    @Autowired
    private MockMvc mvc;

    @ParameterizedTest
    @ValueSource(strings = {"image/jpeg", "image/*", "image/png, image/jpeg;q=0.9", "text/event-stream",
        "application/xml", "*/*;q=0.1"})
    void everyProblemTypeIsProblemJsonWhateverTheAcceptHeaderSays(String accept) throws Exception {
        for (ProblemType type : ProblemType.values()) {
            MvcResult result = mvc.perform(get("/v1/probe/problem/" + type.name()).header("Accept", accept))
                .andExpect(status().is(type.status()))
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:home-control:problem:" + type.slug())).andReturn();
            assertThat(result.getResponse().getContentType()).startsWith(PROBLEM_JSON);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"image/jpeg", "image/*", "image/png", "application/xml"})
    void anUnknownPathIsAProblemNotFoundForAnImageCaller(String accept) throws Exception {
        mvc.perform(get("/v1/nothing-here/art").header("Accept", accept)).andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value("urn:home-control:problem:not-found"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"image/jpeg", "image/*", "image/png", "application/xml"})
    void aWrongMethodIsAProblemForAnImageCaller(String accept) throws Exception {
        mvc.perform(delete("/v1/state").header("Accept", accept)).andExpect(status().isMethodNotAllowed())
            .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value("urn:home-control:problem:method-not-allowed"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"image/jpeg", "image/*", "image/png", "application/xml"})
    void aForbiddenOriginIsAProblemForAnImageCaller(String accept) throws Exception {
        mvc.perform(get("/v1/state").header("Accept", accept).header("Origin", "https://evil.example"))
            .andExpect(status().isForbidden()).andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value("urn:home-control:problem:forbidden-origin"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"image/jpeg", "image/*", "image/png", "application/xml"})
    void anUnexpectedFailureIsAProblemInternalForAnImageCaller(String accept) throws Exception {
        mvc.perform(get("/v1/probe/boom").header("Accept", accept)).andExpect(status().isInternalServerError())
            .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value("urn:home-control:problem:internal"));
    }

    @Test
    void anInvalidAcceptHeaderOnAnUnknownPathStillGetsAProblem() throws Exception {
        mvc.perform(get("/v1/nothing-here/art").header("Accept", "not a media type"))
            .andExpect(status().isNotFound()).andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON));
    }
}
