package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.room.RoomStates;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The group, ungroup, favourite and stream endpoints on the real queues and executor. */
class SonosTopologyApiTest extends SonosApiTestBase {

    @Autowired
    private RoomStates states;

    @BeforeEach
    void aFavouriteIsListed() {
        List<Favourite> listed = List.of(new Favourite("FV:2/1", "Jazz Mix", FavouriteType.INSTANT_PLAY,
            "x-sonosapi-stream:9", "<DIDL/>", "object.item.audioItem.audioBroadcast"));
        // The favourites cache reads the fake in the background (at start, on a topology change, on its poll); a read
        // that landed after the list below was told would replace it with an empty one. The fake answers the same
        // list, so whichever lands last leaves it in place.
        sonos.favouritesAre(new CallResult.Ok<>(listed));
        states.favouritesLoaded(listed);
    }

    private MockHttpServletResponse performAndWait(MockHttpServletRequestBuilder builder) throws Exception {
        MvcResult result = mvc.perform(builder.header("Prefer", "wait=10")).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mvc.perform(asyncDispatch(result)).andReturn();
        }
        return result.getResponse();
    }

    @Test
    void anUngroupIs202AndTheRoomLeavesItsGroup() throws Exception {
        MvcResult accepted = mvc.perform(post("/v1/rooms/room_2/ungroup")).andExpect(status().isAccepted())
            .andExpect(header().string("Location", Matchers.startsWith("/v1/commands/")))
            .andExpect(jsonPath("$.commandId").isNotEmpty()).andReturn();

        // the fake records a call before it regroups, so only the command's end says the group has changed
        awaitSucceeded(accepted);
        assertThat(sonos.calls()).contains("leave(2)");
    }

    @Test
    void aGroupOfARoomAlreadyInTheGroupSucceedsAsANoopUnderPreferWait() throws Exception {
        MockHttpServletResponse response = performAndWait(json(post("/v1/rooms/room_2/group"),
            "{\"to\":\"room_1\"}"));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat((String) JsonPath.read(response.getContentAsString(), "$.status")).isEqualTo("succeeded");
        assertThat(sonos.calls()).doesNotContain("join(2,1)");
    }

    @Test
    void aToggleWithNoConfiguredDefaultCoordinatorIs400() throws Exception {
        mvc.perform(post("/v1/rooms/room_2/group/toggle")).andExpect(status().isBadRequest())
            .andExpect(problem("invalid-request")).andExpect(jsonPath("$.reason").value("no-default-coordinator"));
    }

    @Test
    void aGroupWithNoTargetAndNoConfiguredDefaultIs400WithItsReason() throws Exception {
        List<String> before = sonos.calls();
        mvc.perform(post("/v1/rooms/room_2/group")).andExpect(status().isBadRequest())
            .andExpect(problem("invalid-request"))
            .andExpect(jsonPath("$.reason").value("no-default-coordinator"));
        assertThat(sonos.commandsSince(before)).isEmpty();
    }

    @Test
    void aTargetThatIsNotARoomIs400AndAGroupOfItselfIs409() throws Exception {
        mvc.perform(json(post("/v1/rooms/room_2/group"), "{\"to\":\"kitchen\"}"))
            .andExpect(status().isBadRequest()).andExpect(problem("invalid-request"))
            .andExpect(jsonPath("$.reason").value("unknown-target"));
        mvc.perform(json(post("/v1/rooms/room_2/group"), "{\"to\":\"room_2\"}"))
            .andExpect(status().isConflict()).andExpect(problem("conflict"))
            .andExpect(jsonPath("$.reason").value("self-join"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/rooms/nowhere/group", "/v1/rooms/nowhere/ungroup", "/v1/rooms/nowhere/group/toggle",
        "/v1/rooms/nowhere/stream", "/v1/rooms/nowhere/favourites/jazz_mix"})
    void anUnknownRoomIs404OnEveryTopologyEndpoint(String path) throws Exception {
        mvc.perform(post(path)).andExpect(status().isNotFound())
            .andExpect(problem("unknown-resource"));
    }

    @Test
    void aFavouriteIs202AndIsPlayedOnTheCoordinator() throws Exception {
        mvc.perform(post("/v1/rooms/room_2/favourites/jazz_mix")).andExpect(status().isAccepted());

        Eventually.await("the play", () -> sonos.calls().contains("playFavourite(1)"));
    }

    @Test
    void aFavouriteWithMembersAndAVolumeSetsTheVolumeBeforeItPlays() throws Exception {
        MockHttpServletResponse response = performAndWait(json(post("/v1/rooms/room_1/favourites/jazz_mix"),
            "{\"members\":[\"room_2\"],\"volume\":20}"));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(sonos.calls()).containsSubsequence("setVolume(1,20)", "setVolume(2,20)", "playFavourite(1)");
    }

    @Test
    void anUnknownFavouriteIs404() throws Exception {
        mvc.perform(post("/v1/rooms/room_1/favourites/nothing")).andExpect(status().isNotFound())
            .andExpect(problem("unknown-resource"));
        assertThat(sonos.calls()).doesNotContain("playFavourite(1)");
    }

    @Test
    void membersThatAreNotRoomsAre400WithTheOffendingKeys() throws Exception {
        mvc.perform(json(post("/v1/rooms/room_1/favourites/jazz_mix"), "{\"members\":[\"zzz\",\"aaa\"]}"))
            .andExpect(status().isBadRequest()).andExpect(problem("invalid-request"))
            .andExpect(jsonPath("$.invalidMembers").value("aaa,zzz"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"volume\":101}", "{\"members\":\"room_2\"}", "{\"members\":[\"room_1\"]}", "[]"})
    void aBadPlayBodyIs400(String body) throws Exception {
        mvc.perform(json(post("/v1/rooms/room_1/favourites/jazz_mix"), body)).andExpect(status().isBadRequest())
            .andExpect(problem("invalid-request"));
    }

    @Test
    void aStreamIs202AndIsPlayed() throws Exception {
        mvc.perform(json(post("/v1/rooms/room_2/stream"), "{\"url\":\"http://h.example.com/a\",\"title\":\"Radio\"}"))
            .andExpect(status().isAccepted());

        Eventually.await("the play", () -> sonos.calls().contains("playStream(1,Radio)"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"url\":\"ftp://h.example.com/a\",\"title\":\"T\"}",
        "{\"url\":\"http://h.example.com/a\"}", "{\"url\":\"http://h.example.com/a\",\"title\":\"\"}"})
    void aBadStreamBodyIs400AndNothingIsSent(String body) throws Exception {
        List<String> before = sonos.calls();
        mvc.perform(json(post("/v1/rooms/room_1/stream"), body)).andExpect(status().isBadRequest())
            .andExpect(problem("invalid-request"));
        assertThat(sonos.commandsSince(before)).isEmpty();
    }

    @Test
    void anOfflineRoomIs503OnEveryTopologyEndpoint() throws Exception {
        sonos.statusOf(2, false, false);
        sonos.statusChanged(2);
        Eventually.await("room_2 offline", () -> {
            try {
                String body = mvc.perform(get("/v1/rooms/room_2")).andReturn().getResponse().getContentAsString();
                return !(Boolean) JsonPath.read(body, "$.reported.online");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });

        for (String path : new String[] {"/v1/rooms/room_2/ungroup", "/v1/rooms/room_2/favourites/jazz_mix"}) {
            mvc.perform(post(path)).andExpect(status().isServiceUnavailable())
                .andExpect(problem("device-offline"));
        }
        mvc.perform(json(post("/v1/rooms/room_2/stream"), "{\"url\":\"http://h.example.com/a\",\"title\":\"T\"}"))
            .andExpect(status().isServiceUnavailable()).andExpect(problem("device-offline"));
        mvc.perform(json(post("/v1/rooms/room_1/group"), "{\"to\":\"room_2\"}"))
            .andExpect(status().isServiceUnavailable()).andExpect(problem("device-offline"));
    }
}
