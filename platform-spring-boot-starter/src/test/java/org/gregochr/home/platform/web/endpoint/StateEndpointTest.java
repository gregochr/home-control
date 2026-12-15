package org.gregochr.home.platform.web.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.Ramps;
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

    @Autowired
    private StateStore store;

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

    @Test
    void aRampInTheStoreIsServedWithEveryMemberAndPlainNumbers() throws Exception {
        store.update(LampController.lamp("hall"), state -> state.withRamp(Ramps.hue()));
        String body;
        try {
            body = mvc.perform(get("/v1/state")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        } finally {
            store.update(LampController.lamp("hall"), state -> state.withRamp(null));
        }

        JsonMapper json = JsonMapper.builder().build();
        assertThat(json.readTree(body).at("/resources/lamps~1hall/ramp")).isEqualTo(json.readTree("""
            {"commandId":"00000000-0000-4000-8000-000000000042","rampKey":"dusk-1","curve":"cubic",
             "from":60.00,"to":0.00,"mirekFrom":222,"mirekTo":500,"durationMs":2100000,
             "startAt":"2026-12-14T22:00:00.000Z","endAt":"2026-12-14T22:35:00.000Z","thenOff":true,
             "state":"running","failures":0,"lastProblem":null}"""));
        assertThat(body).contains("\"from\":60.00,\"to\":0.00,");
    }
}
