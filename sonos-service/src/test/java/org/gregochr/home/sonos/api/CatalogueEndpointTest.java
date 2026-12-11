package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.gregochr.home.platform.core.testing.Eventually;
import org.junit.jupiter.api.Test;

/** {@code GET /v1/catalogue}: the rooms, the household and the favourites, from the cache and never the speakers. */
class CatalogueEndpointTest extends SonosApiTestBase {

    @Test
    void itListsTheRoomsAndTheFavouritesWithoutCallingASpeaker() throws Exception {
        Eventually.await("the background reads", () -> sonos.calls().containsAll(
            List.of("favourites", "model(1)", "model(2)")));
        List<String> before = sonos.calls();

        mvc.perform(get("/v1/catalogue")).andExpect(status().isOk())
            .andExpect(jsonPath("$.rooms.length()").value(2)).andExpect(jsonPath("$.rooms[0].key").value("room_1"))
            .andExpect(jsonPath("$.rooms[0].name").value("Room 1"))
            .andExpect(jsonPath("$.rooms[1].key").value("room_2"))
            .andExpect(jsonPath("$.rooms[0].pinned").value(false))
            .andExpect(jsonPath("$.rooms[1].pinned").value(false))
            .andExpect(jsonPath("$.favourites").isEmpty()).andExpect(jsonPath("$.households").isEmpty())
            .andExpect(jsonPath("$.unresolved").isEmpty());

        assertThat(sonos.calls()).isEqualTo(before);
    }
}
