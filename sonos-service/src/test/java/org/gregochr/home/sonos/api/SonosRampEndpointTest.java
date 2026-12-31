package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.Gate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** {@code POST} and {@code DELETE} of a room's ramp on the real queues, executor and ramp runner. */
class SonosRampEndpointTest extends SonosApiTestBase {

    private static final String RAMP = "/v1/rooms/room_1/ramp";
    private static final String BODY = "{\"rampKey\":\"sleep-1\",\"curve\":\"linear\",\"from\":20,\"to\":10,"
        + "\"durationMs\":3600000}";

    @AfterEach
    void noRampIsLeftRunning() throws Exception {
        mvc.perform(delete(RAMP));
    }

    private void startTheRamp() throws Exception {
        MvcResult started = mvc.perform(json(post(RAMP), BODY).header("Prefer", "wait=10")).andReturn();
        if (started.getRequest().isAsyncStarted()) {
            started = mvc.perform(asyncDispatch(started)).andReturn();
        }
        assertThat(started.getResponse().getContentAsString()).as("the answer").contains("running");
        assertThat(started.getResponse().getStatus()).isEqualTo(202);
        assertThat(started.getResponse().getContentAsString())
            .contains("\"status\":\"running\"");
    }

    @Test
    void aRampIsAcceptedAndRunsUntilItIsCancelled() throws Exception {
        startTheRamp();

        mvc.perform(delete(RAMP)).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("cancelled"))
            .andExpect(jsonPath("$.cancelReason").value("deleted"));
    }

    @Test
    void aRampWithoutABodyIs400() throws Exception {
        mvc.perform(post(RAMP)).andExpect(status().isBadRequest()).andExpect(problem("invalid-request"));
    }

    @Test
    void aRampOfAnUnknownRoomIs404() throws Exception {
        mvc.perform(json(post("/v1/rooms/nowhere/ramp"), BODY)).andExpect(status().isNotFound())
            .andExpect(header().string("Content-Type", "application/problem+json"));
    }

    @Test
    void cancellingWhereThereIsNoRampIs404NoRamp() throws Exception {
        mvc.perform(delete(RAMP)).andExpect(status().isNotFound()).andExpect(problem("not-found"))
            .andExpect(jsonPath("$.reason").value("no-ramp"));
    }

    @Test
    void cancellingARampByAnotherKeyIs404NoRampAndLeavesTheRamp() throws Exception {
        startTheRamp();

        mvc.perform(delete(RAMP).param("rampKey", "other")).andExpect(status().isNotFound())
            .andExpect(jsonPath("$.reason").value("no-ramp"));
        mvc.perform(delete(RAMP).param("rampKey", "sleep-1")).andExpect(status().isOk());
    }

    @Test
    void cancellingTheRampOfAnUnknownRoomIs404() throws Exception {
        mvc.perform(delete("/v1/rooms/nowhere/ramp")).andExpect(status().isNotFound());
    }

    @Test
    void aRampThatIsAlreadyPausingTheRoomCanNoLongerBeCancelled() throws Exception {
        Gate gate = sonos.hold(Step.PAUSE, 1);
        MvcResult accepted;
        try {
            accepted = mvc.perform(json(post(RAMP), "{\"rampKey\":\"short\",\"curve\":\"linear\",\"from\":20,"
                + "\"to\":10,\"durationMs\":1000,\"thenOff\":true}")).andExpect(status().isAccepted()).andReturn();
            gate.awaitEntered();

            mvc.perform(delete(RAMP)).andExpect(status().isConflict()).andExpect(problem("conflict"))
                .andExpect(jsonPath("$.reason").value("ramp-ending"));
        } finally {
            gate.release();
        }
        awaitSucceeded(accepted);
    }
}
