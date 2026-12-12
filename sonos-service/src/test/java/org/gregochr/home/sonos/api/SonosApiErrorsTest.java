package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.platform.core.testing.Eventually;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The 400 for each bad body, the 404 for an unknown or gone name and the 503 for an offline room. */
class SonosApiErrorsTest extends SonosApiTestBase {

    static Stream<Arguments> badBodies() {
        return Stream.of(
            Arguments.of("/v1/rooms/room_1/volume", "{}"),
            Arguments.of("/v1/rooms/room_1/volume", "{\"volume\":-1}"),
            Arguments.of("/v1/rooms/room_1/volume", "{\"volume\":101}"),
            Arguments.of("/v1/rooms/room_1/volume", "{\"volume\":\"loud\"}"),
            Arguments.of("/v1/rooms/room_1/volume", "{\"volume\":30.5}"),
            Arguments.of("/v1/rooms/room_1/volume", "[]"),
            Arguments.of("/v1/rooms/room_1/volume", "{\"value\":30}"),
            Arguments.of("/v1/rooms/room_1/group-volume", "{\"value\":30}"),
            Arguments.of("/v1/rooms/room_1/group-volume", "{}"),
            Arguments.of("/v1/rooms/room_1/group-volume", "{\"volume\":101}"),
            Arguments.of("/v1/rooms/room_1/group-volume", "[]"));
    }

    @ParameterizedTest
    @MethodSource("badBodies")
    void aBadBodyIs400ProblemJsonAndRunsNothing(String path, String body) throws Exception {
        List<String> before = sonos.calls();
        mvc.perform(json(put(path), body)).andExpect(status().isBadRequest())
            .andExpect(header().string("Content-Type", "application/problem+json"))
            .andExpect(problem("invalid-request"))
            .andExpect(jsonPath("$.status").value(400)).andExpect(jsonPath("$.detail").isNotEmpty());
        assertThat(sonos.commandsSince(before)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/rooms/room_1/volume", "/v1/rooms/room_1/group-volume"})
    void theOldValueFieldIs400NamingTheMissingVolume(String path) throws Exception {
        List<String> before = sonos.calls();
        mvc.perform(json(put(path), "{\"value\":30}")).andExpect(status().isBadRequest())
            .andExpect(problem("invalid-request"))
            .andExpect(jsonPath("$.detail").value("volume must be an integer from 0 to 100"));
        assertThat(sonos.commandsSince(before)).isEmpty();
    }

    @Test
    void aVolumePutWithNoBodyIs400() throws Exception {
        mvc.perform(put("/v1/rooms/room_1/volume")).andExpect(status().isBadRequest())
            .andExpect(problem("invalid-request"));
    }

    @Test
    void aBodyThatIsNotJsonIs400() throws Exception {
        mvc.perform(json(put("/v1/rooms/room_1/volume"), "{not json")).andExpect(status().isBadRequest())
            .andExpect(problem("invalid-request"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/rooms/nowhere/play", "/v1/rooms/Room%201/pause", "/v1/rooms/1room/playpause",
        "/v1/rooms/nowhere/next", "/v1/rooms/nowhere/previous", "/v1/rooms/nowhere/volume/up",
        "/v1/rooms/nowhere/volume/down", "/v1/rooms/nowhere/mute", "/v1/rooms/nowhere/unmute",
        "/v1/rooms/nowhere/mute/toggle"})
    void anUnknownNameIs404UnknownResource(String path) throws Exception {
        mvc.perform(post(path)).andExpect(status().isNotFound())
            .andExpect(problem("unknown-resource"));
    }

    @Test
    void aVolumePutOnAnUnknownRoomIs404BeforeABadBodyIs400() throws Exception {
        mvc.perform(json(put("/v1/rooms/nowhere/volume"), "{}")).andExpect(status().isNotFound())
            .andExpect(problem("unknown-resource"));
        mvc.perform(json(put("/v1/rooms/nowhere/group-volume"), "{}")).andExpect(status().isNotFound())
            .andExpect(problem("unknown-resource"));
    }

    @Test
    void anUnknownRoomResourceIs404() throws Exception {
        mvc.perform(get("/v1/rooms/nowhere")).andExpect(status().isNotFound())
            .andExpect(problem("unknown-resource"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/zones/room_1/play", "/v1/rooms/room_1/dim"})
    void aPathThatIsNoEndpointIs404(String path) throws Exception {
        mvc.perform(post(path)).andExpect(status().isNotFound()).andExpect(problem("not-found"));
    }

    @Test
    void anOfflineRoomIs503DeviceOfflineOnEveryCommand() throws Exception {
        sonos.statusOf(2, false, false);
        sonos.statusChanged(2);
        Eventually.await("room_2 offline", () -> !online("room_2"));

        for (String path : new String[] {"/v1/rooms/room_2/play", "/v1/rooms/room_2/pause",
            "/v1/rooms/room_2/playpause", "/v1/rooms/room_2/next", "/v1/rooms/room_2/previous",
            "/v1/rooms/room_2/volume/up", "/v1/rooms/room_2/volume/down", "/v1/rooms/room_2/mute",
            "/v1/rooms/room_2/unmute", "/v1/rooms/room_2/mute/toggle"}) {
            mvc.perform(post(path)).andExpect(status().isServiceUnavailable())
                .andExpect(problem("device-offline"))
                .andExpect(header().exists("Retry-After"));
        }
        for (String path : new String[] {"/v1/rooms/room_2/volume", "/v1/rooms/room_2/group-volume"}) {
            MockHttpServletRequestBuilder builder = json(put(path), "{\"volume\":30}");
            mvc.perform(builder).andExpect(status().isServiceUnavailable()).andExpect(problem("device-offline"));
        }
    }

    private boolean online(String key) {
        try {
            String body = mvc.perform(get("/v1/rooms/" + key)).andReturn().getResponse().getContentAsString();
            return JsonPath.read(body, "$.reported.online");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
