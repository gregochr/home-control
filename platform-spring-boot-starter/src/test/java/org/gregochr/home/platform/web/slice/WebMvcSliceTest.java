package org.gregochr.home.platform.web.slice;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.gregochr.home.platform.web.fixture.ProbeController;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/**
 * A service's own {@code @WebMvcTest} gets the problem advice and the filters without importing anything, because
 * the web auto-configuration is registered for the web slice.
 */
@Tag("spring")
@WebMvcTest(ProbeController.class)
@Import(ProbeController.class)
class WebMvcSliceTest {

    /** The slice's configuration: nothing but the controller under test. */
    @SpringBootConfiguration
    static class Config {
    }

    @Autowired
    private MockMvc mvc;

    @Test
    void anUnexpectedFailureIsProblemJsonInTheSlice() throws Exception {
        mvc.perform(get("/v1/probe/boom")).andExpect(status().isInternalServerError())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.type").value("urn:home-control:problem:internal"));
    }

    @Test
    void theOriginGateIsInTheSliceToo() throws Exception {
        mvc.perform(get("/v1/probe/mdc").header("Origin", "https://evil.example")).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.type").value("urn:home-control:problem:forbidden-origin"));
    }

    @Test
    void theClientLabelIsInTheSliceToo() throws Exception {
        mvc.perform(get("/v1/probe/mdc").header("X-Client-Id", "deck_one")).andExpect(status().isOk())
            .andExpect(jsonPath("$.client").value("deck_one"));
    }
}
