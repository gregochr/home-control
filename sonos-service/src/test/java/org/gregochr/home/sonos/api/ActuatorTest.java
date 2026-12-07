package org.gregochr.home.sonos.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The actuator exposes health and nothing else: no environment, no configuration properties, no beans. */
class ActuatorTest extends SonosApiTestBase {

    @Test
    void healthIsServed() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/env", "/actuator/configprops", "/actuator/beans", "/actuator/mappings",
        "/actuator/info", "/actuator/loggers", "/actuator/heapdump", "/actuator/threaddump"})
    void nothingElseIsExposed(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isNotFound());
    }

    @Test
    void theIndexListsOnlyHealth() throws Exception {
        mvc.perform(get("/actuator")).andExpect(status().isOk())
            .andExpect(jsonPath("$._links.health").exists())
            .andExpect(jsonPath("$._links.env").doesNotExist())
            .andExpect(jsonPath("$._links.configprops").doesNotExist());
    }
}
