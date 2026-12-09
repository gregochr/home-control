package org.gregochr.home.hue.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.stream.Stream;

import org.gregochr.home.hue.config.StubBeans;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The 400 for each bad body, the 404 for an unknown name and the 503 for an offline bridge, on every endpoint. */
class HueApiErrorsTest extends HueApiTestBase {

    static Stream<Arguments> badBodies() {
        return Stream.of(
            Arguments.of("POST", "/v1/rooms/room_1/on", "{\"transitionMs\":-1}"),
            Arguments.of("POST", "/v1/rooms/room_1/off", "{\"transitionMs\":6553501}"),
            Arguments.of("POST", "/v1/rooms/room_1/toggle", "{\"transitionMs\":\"fast\"}"),
            Arguments.of("PUT", "/v1/rooms/room_1/light", "{}"),
            Arguments.of("PUT", "/v1/rooms/room_1/light", "{\"brightness\":0}"),
            Arguments.of("PUT", "/v1/rooms/room_1/light", "{\"brightness\":100.5}"),
            Arguments.of("PUT", "/v1/rooms/room_1/light", "{\"mirek\":152}"),
            Arguments.of("PUT", "/v1/rooms/room_1/light", "{\"on\":false,\"brightness\":10}"),
            Arguments.of("PUT", "/v1/rooms/room_1/light", "[]"),
            Arguments.of("POST", "/v1/scenes/room_1_scene_1/recall", "{\"mode\":\"loud\"}"),
            Arguments.of("POST", "/v1/scenes/room_1_scene_1/recall", "{\"brightness\":101}"),
            Arguments.of("POST", "/v1/bridge/home/all-off", "{\"transitionMs\":1.5}"),
            Arguments.of("POST", "/v1/rooms/room_1/snapshot/restore", "{}"),
            Arguments.of("POST", "/v1/rooms/room_1/snapshot/restore", "{\"transitionMs\":-1}"),
            Arguments.of("POST", "/v1/zones/zone_a/snapshot/restore",
                "{\"transitionMs\":1000,\"positionMs\":0,\"durationMs\":1000}"),
            Arguments.of("POST", "/v1/zones/zone_a/snapshot/restore", "{\"positionMs\":1000}"),
            Arguments.of("POST", "/v1/zones/zone_a/snapshot/restore", "{\"durationMs\":1000}"),
            Arguments.of("POST", "/v1/zones/zone_a/snapshot/restore", "{\"positionMs\":2000,\"durationMs\":1000}"),
            Arguments.of("POST", "/v1/zones/zone_a/snapshot/restore", "{\"positionMs\":-1,\"durationMs\":1000}"),
            Arguments.of("POST", "/v1/zones/zone_a/snapshot/restore", "[]"));
    }

    @ParameterizedTest
    @MethodSource("badBodies")
    void aBadBodyIs400ProblemJsonAndEnqueuesNothing(String method, String path, String body) throws Exception {
        MockHttpServletRequestBuilder builder = method.equals("PUT") ? put(path) : post(path);
        mvc.perform(json(builder, body)).andExpect(status().isBadRequest())
            .andExpect(header().string("Content-Type", "application/problem+json"))
            .andExpect(jsonPath("$.type").value(PROBLEM + "invalid-request")).andExpect(jsonPath("$.status")
                .value(400)).andExpect(jsonPath("$.detail").isNotEmpty());
        assertThat(StubBeans.RUN).isEmpty();
    }

    @Test
    void aBodyThatIsNotJsonIsA400() throws Exception {
        mvc.perform(json(post("/v1/rooms/room_1/on"), "{not json")).andExpect(status().isBadRequest())
            .andExpect(problem("invalid-request"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/rooms/nowhere/on", "/v1/zones/room_1/off", "/v1/rooms/zone_a/toggle",
        "/v1/rooms/Room%201/on", "/v1/rooms/1room/off", "/v1/scenes/nowhere/recall", "/v1/scenes/Bad%20Key/recall",
        "/v1/rooms/nowhere/snapshot", "/v1/zones/room_1/snapshot", "/v1/rooms/nowhere/snapshot/restore",
        "/v1/zones/Bad%20Key/snapshot/restore"})
    void anUnknownNameIs404UnknownResource(String path) throws Exception {
        mvc.perform(post(path)).andExpect(status().isNotFound())
            .andExpect(jsonPath("$.type").value(PROBLEM + "unknown-resource"));
        assertThat(StubBeans.RUN).isEmpty();
    }

    @Test
    void anUnknownNameIs404BeforeABadBodyIs400() throws Exception {
        mvc.perform(json(post("/v1/rooms/nowhere/on"), "{\"transitionMs\":-1}")).andExpect(status().isNotFound())
            .andExpect(problem("unknown-resource"));
    }

    @Test
    void aLightPutOnAnUnknownRoomIs404() throws Exception {
        mvc.perform(json(put("/v1/rooms/nowhere/light"), "{\"on\":true}")).andExpect(status().isNotFound())
            .andExpect(problem("unknown-resource"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/lights/light_1/on", "/v1/bridge/other/all-off", "/v1/rooms/room_1/dim"})
    void aPathThatIsNoEndpointIs404Problem(String path) throws Exception {
        mvc.perform(post(path)).andExpect(status().isNotFound()).andExpect(problem("not-found"));
    }

    @Test
    void whenTheBridgeIsOfflineEveryCommandIs503DeviceOffline() throws Exception {
        service.online(false);
        for (String path : new String[] {"/v1/rooms/room_1/on", "/v1/zones/zone_a/off", "/v1/rooms/room_1/toggle",
            "/v1/scenes/room_1_scene_1/recall", "/v1/bridge/home/all-off", "/v1/rooms/room_1/snapshot",
            "/v1/zones/zone_a/snapshot/restore"}) {
            mvc.perform(post(path)).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.type").value(PROBLEM + "device-offline"))
                .andExpect(header().exists("Retry-After"));
        }
        mvc.perform(json(put("/v1/rooms/room_1/light"), "{\"on\":true}")).andExpect(status().isServiceUnavailable())
            .andExpect(problem("device-offline"));
        assertThat(StubBeans.RUN).isEmpty();
    }

    @Test
    void anUnknownNameIs404BeforeABadRestoreBodyIs400() throws Exception {
        mvc.perform(json(post("/v1/rooms/nowhere/snapshot/restore"), "{}")).andExpect(status().isNotFound())
            .andExpect(problem("unknown-resource"));
    }

    @Test
    void anOfflineBridgeIs503BeforeABadRestoreBodyIs400() throws Exception {
        service.online(false);
        mvc.perform(json(post("/v1/rooms/room_1/snapshot/restore"), "{}")).andExpect(status().isServiceUnavailable())
            .andExpect(problem("device-offline"));
    }

    @Test
    void anOfflineBridgeIs503EvenForANameThatDoesNotExist() throws Exception {
        service.online(false);
        mvc.perform(post("/v1/rooms/nowhere/on")).andExpect(status().isServiceUnavailable())
            .andExpect(problem("device-offline"));
    }
}
