package org.gregochr.home.sonos.api;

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

/** What {@code GET /v1/catalogue} says of stations: which item plays a favourite, and what can be played at all. */
class CatalogueItemsEndpointTest extends SonosApiTestBase {

    @Autowired
    private RoomStates states;

    @Test
    void aFavouriteOfAStationSaysWhichItemPlaysItAndTheCatalogueWhatCanBePlayed() throws Exception {
        List<Favourite> listed = List.of(
            PactHousehold.instantPlay("FV:2/4", "Calm",
                "x-sonosapi-stream:global_svc_374?sid=279&flags=8292&sn=1"),
            PactHousehold.instantPlay("FV:2/5", "Other", "x-sonosapi-stream:s901?sid=254"),
            PactHousehold.instantPlay("FV:2/6", "Zed album",
                "x-rincon-cpcontainer:1004206calbum%3a1234567890?sid=204&flags=8300&sn=1"));
        sonos.favouritesAre(new CallResult.Ok<>(listed));
        states.favouritesLoaded(listed);
        Eventually.await("the favourites in the catalogue", () -> states.catalogue().favourites().size() == 3);

        mvc.perform(get("/v1/catalogue")).andExpect(status().isOk())
            .andExpect(jsonPath("$.favourites[0].item.provider").value("global-player"))
            .andExpect(jsonPath("$.favourites[0].item.type").value("station"))
            .andExpect(jsonPath("$.favourites[0].item.id").value("global_svc_374"))
            .andExpect(jsonPath("$.favourites[1].item").value(nullValue()))
            .andExpect(jsonPath("$.favourites[2].item.provider").value("apple-music"))
            .andExpect(jsonPath("$.favourites[2].item.type").value("album"))
            .andExpect(jsonPath("$.favourites[2].item.id").value("1234567890"))
            .andExpect(jsonPath("$.items[?(@.provider=='global-player')].types[*]").value("station"))
            .andExpect(jsonPath("$.items[?(@.provider=='apple-music')].types[*]",
                contains("playlist", "album", "track")))
            .andExpect(content().string(not(containsString("sid=279"))));
    }
}
