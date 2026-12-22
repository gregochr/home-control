package org.gregochr.home.hue.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.gregochr.home.hue.config.StubBeans;
import org.junit.jupiter.api.Test;

/** A queue that is full refuses a brightness step with 429, as it does any command. */
class BrightnessStepApiTest extends HueApiTestBase {

    private static final String UP = "/v1/rooms/room_1/brightness/up";
    private static final String DOWN = "/v1/rooms/room_1/brightness/down";

    @Test
    void aStepOnAFullQueueIs429() throws Exception {
        StubBeans.Gate gate = StubBeans.holdNextRun();
        mvc.perform(post(UP)).andExpect(status().isAccepted());
        gate.awaitEntered();
        // Up and down never combine, so sixteen of them alternating fill the queue behind the one that is running.
        for (int index = 0; index < 16; index++) {
            mvc.perform(post(index % 2 == 0 ? DOWN : UP)).andExpect(status().isAccepted());
        }

        mvc.perform(post(DOWN)).andExpect(status().isTooManyRequests())
            .andExpect(header().exists("Retry-After"));
        gate.release();
    }
}
