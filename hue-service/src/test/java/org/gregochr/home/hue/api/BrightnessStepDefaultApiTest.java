package org.gregochr.home.hue.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.gregochr.home.hue.command.BrightnessStepSpec;
import org.gregochr.home.hue.config.StubBeans;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** The configured {@code hue.brightness-step} is the step of a command that names none. */
@TestPropertySource(properties = "hue.brightness-step=12")
class BrightnessStepDefaultApiTest extends HueApiTestBase {

    @Test
    void aStepWithNoBodyUsesTheConfiguredStepAndOneThatNamesAStepKeepsIt() throws Exception {
        mvc.perform(post("/v1/rooms/room_1/brightness/up")).andExpect(status().isAccepted());
        StubBeans.awaitRun(new BrightnessStepSpec(BrightnessStepSpec.Direction.UP, 12, null));

        mvc.perform(json(post("/v1/zones/zone_a/brightness/down"), "{\"step\":3}")).andExpect(status().isAccepted());
        StubBeans.awaitRun(new BrightnessStepSpec(BrightnessStepSpec.Direction.DOWN, 3, null));
    }
}
