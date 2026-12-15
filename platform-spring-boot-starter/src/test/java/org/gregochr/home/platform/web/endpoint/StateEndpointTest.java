package org.gregochr.home.platform.web.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.web.fixture.LampController;
import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/** The state endpoint, as served by the fixture service. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class)
@AutoConfigureMockMvc
@Import(ManualTime.class)
// Asserts the exact state of the shared lamps: take a clean context, not one another class has commanded.
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class StateEndpointTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CommandQueues queues;

    @Test
    void servesEveryRegisteredResourceWithItsFullStateInPathOrder() throws Exception {
        queues.updateReported(LampController.lamp("desk"), java.util.Map.of("power", "on"));

        String body = mvc.perform(get("/v1/state")).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();

        JsonMapper json = JsonMapper.builder().build();
        assertThat(json.readTree(body)).isEqualTo(json.readTree("""
            {"service":"lamp","resources":{
              "lamps/desk":{"reported":{"power":"on"},"desired":null,"pendingCommandId":null,"ramp":null},
              "lamps/hall":{"reported":null,"desired":null,"pendingCommandId":null,"ramp":null}}}"""));
    }
}
