package org.gregochr.home.hue.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Path;

import org.gregochr.home.hue.bridge.BridgeMonitor;
import org.gregochr.home.hue.config.HueServiceApplication;
import org.gregochr.home.hue.config.StubBeans;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** The actuator exposes health and nothing else: no environment, no configuration properties, no beans. */
@Tag("spring")
@SpringBootTest(classes = HueServiceApplication.class, properties = {"hue.bridge-ip=127.0.0.1",
    "hue.bridge-id=0000000000000000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(StubBeans.class)
class ActuatorTest {

    private static final Path KEY = StubBeans.keyFile();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("hue.app-key-file", KEY::toString);
    }

    @MockitoBean
    private BridgeMonitor monitor;

    @Autowired
    private MockMvc mvc;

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
