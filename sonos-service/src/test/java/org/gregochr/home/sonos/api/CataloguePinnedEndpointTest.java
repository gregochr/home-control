package org.gregochr.home.sonos.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** {@code GET /v1/catalogue} says which room keys came from a pin in the configuration. */
class CataloguePinnedEndpointTest extends SonosApiTestBase {

    @DynamicPropertySource
    static void pins(DynamicPropertyRegistry registry) {
        registry.add("sonos.pins.rooms.kitchen", () -> FakeIds.player(2).hashed());
    }

    @Test
    void aPinnedRoomIsPinnedAndADerivedOneIsNot() throws Exception {
        mvc.perform(get("/v1/catalogue")).andExpect(status().isOk())
            .andExpect(jsonPath("$.rooms.length()").value(2))
            .andExpect(jsonPath("$.rooms[0].key").value("kitchen"))
            .andExpect(jsonPath("$.rooms[0].pinned").value(true))
            .andExpect(jsonPath("$.rooms[1].key").value("room_1"))
            .andExpect(jsonPath("$.rooms[1].pinned").value(false))
            .andExpect(jsonPath("$.unresolved").isEmpty());
    }
}
