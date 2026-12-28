package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.room.RoomStates;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** {@code GET /v1/catalogue}: the rooms, the household and the favourites, from the cache and never the speakers. */
class CatalogueEndpointTest extends SonosApiTestBase {

    @Autowired
    private RoomStates states;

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

    @Test
    void aFavouriteOfAStationSaysWhichItemPlaysItAndTheCatalogueWhatCanBePlayed() throws Exception {
        List<Favourite> listed = List.of(
            PactHousehold.instantPlay("FV:2/4", "Calm",
                "x-sonosapi-stream:global_svc_374?sid=279&flags=8292&sn=1"),
            PactHousehold.instantPlay("FV:2/5", "Other", "x-sonosapi-stream:s901?sid=254"));
        sonos.favouritesAre(new CallResult.Ok<>(listed));
        states.favouritesLoaded(listed);
        Eventually.await("the favourites in the catalogue", () -> states.catalogue().favourites().size() == 2);

        mvc.perform(get("/v1/catalogue")).andExpect(status().isOk())
            .andExpect(jsonPath("$.favourites[0].item.provider").value("global-player"))
            .andExpect(jsonPath("$.favourites[0].item.type").value("station"))
            .andExpect(jsonPath("$.favourites[0].item.id").value("global_svc_374"))
            .andExpect(jsonPath("$.favourites[1].item").value(nullValue()))
            .andExpect(jsonPath("$.items[?(@.provider=='global-player')].types[*]").value("station"))
            .andExpect(jsonPath("$.items[?(@.provider=='apple-music')].types[*]",
                contains("playlist", "album", "track")))
            .andExpect(content().string(not(containsString("sid=279"))));
    }
}
