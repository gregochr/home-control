package org.gregochr.home.hue.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
            Arguments.of("POST", "/v1/rooms/room_1/off", "{\"transitionMs\":6000001}"),
            Arguments.of("POST", "/v1/rooms/room_1/toggle", "{\"transitionMs\":\"fast\"}"),
            Arguments.of("POST", "/v1/rooms/room_1/brightness/up", "{\"step\":0}"),
            Arguments.of("POST", "/v1/rooms/room_1/brightness/up", "{\"step\":101}"),
            Arguments.of("POST", "/v1/rooms/room_1/brightness/down", "{\"step\":2.5}"),
            Arguments.of("POST", "/v1/rooms/room_1/brightness/down", "{\"step\":\"5\"}"),
            Arguments.of("POST", "/v1/zones/zone_a/brightness/up", "{\"transitionMs\":801}"),
            Arguments.of("POST", "/v1/zones/zone_a/brightness/down", "{\"transitionMs\":-1}"),
            Arguments.of("POST", "/v1/zones/zone_a/brightness/down", "[]"),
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
            Arguments.of("POST", "/v1/zones/zone_a/snapshot/restore", "[]"),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "{" + RAMP + ",\"to\":101}"),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "{" + RAMP + "}"),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "{" + RAMP + ",\"from\":50,\"to\":50}"),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "{" + RAMP + ",\"to\":50,\"mirekFrom\":300}"),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "{" + RAMP + ",\"to\":50,\"mirekTo\":600}"),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "{" + RAMP + ",\"to\":50,\"from\":1.234}"),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "{\"curve\":\"linear\",\"durationMs\":60000,\"to\":5}"),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "{\"rampKey\":\"a b\",\"curve\":\"linear\","
                + "\"durationMs\":60000,\"to\":5}"),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "{\"rampKey\":\"k\",\"curve\":\"ease\","
                + "\"durationMs\":60000,\"to\":5}"),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "{\"rampKey\":\"k\",\"curve\":\"linear\","
                + "\"durationMs\":999,\"to\":5}"),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "{\"rampKey\":\"k\",\"curve\":\"linear\","
                + "\"durationMs\":99999999999,\"to\":5}"),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "{" + RAMP + ",\"to\":5,\"thenOff\":\"yes\"}"),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "{" + RAMP + ",\"to\":5,\"startAt\":\"soon\"}"),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "{" + RAMP + ",\"to\":5,\"startAt\":"
                + "\"2000-01-01T00:00:00Z\"}"),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "{" + RAMP + ",\"to\":5,\"startAt\":"
                + "\"2999-01-01T00:00:00Z\"}"),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "[]"));
    }

    private static final String RAMP = "\"rampKey\":\"k\",\"curve\":\"linear\",\"durationMs\":60000";

    @ParameterizedTest
    @MethodSource("badBodies")
    void aBadBodyIs400ProblemJsonAndEnqueuesNothing(String method, String path, String body) throws Exception {
        MockHttpServletRequestBuilder builder = method.equals("PUT") ? put(path) : post(path);
        mvc.perform(json(builder, body)).andExpect(status().isBadRequest())
            .andExpect(header().string("Content-Type", "application/problem+json"))
            .andExpect(problem("invalid-request")).andExpect(jsonPath("$.status")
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
        "/v1/zones/Bad%20Key/snapshot/restore", "/v1/rooms/nowhere/ramp", "/v1/zones/room_1/ramp",
        "/v1/rooms/nowhere/brightness/up", "/v1/zones/room_1/brightness/down"})
    void anUnknownNameIs404UnknownResource(String path) throws Exception {
        mvc.perform(post(path)).andExpect(status().isNotFound())
            .andExpect(problem("unknown-resource"));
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
            "/v1/zones/zone_a/snapshot/restore", "/v1/rooms/room_1/brightness/up",
            "/v1/zones/zone_a/brightness/down"}) {
            mvc.perform(post(path)).andExpect(status().isServiceUnavailable())
                .andExpect(problem("device-offline"))
                .andExpect(header().exists("Retry-After"));
        }
        mvc.perform(json(put("/v1/rooms/room_1/light"), "{\"on\":true}")).andExpect(status().isServiceUnavailable())
            .andExpect(problem("device-offline"));
        mvc.perform(json(post("/v1/rooms/room_1/ramp"), "{" + RAMP + ",\"to\":50}"))
            .andExpect(status().isServiceUnavailable()).andExpect(problem("device-offline"));
        assertThat(StubBeans.RUN).isEmpty();
    }

    @Test
    void anUnknownNameIs404BeforeABadRampBodyIs400() throws Exception {
        mvc.perform(json(post("/v1/rooms/nowhere/ramp"), "{}")).andExpect(status().isNotFound())
            .andExpect(problem("unknown-resource"));
    }

    @Test
    void deletingARampThatDoesNotExistIs404NoRamp() throws Exception {
        mvc.perform(delete("/v1/rooms/room_1/ramp")).andExpect(status().isNotFound())
            .andExpect(problem("not-found")).andExpect(jsonPath("$.reason").value("no-ramp"));
        mvc.perform(delete("/v1/rooms/room_1/ramp").param("rampKey", "k")).andExpect(status().isNotFound())
            .andExpect(jsonPath("$.reason").value("no-ramp"));
    }

    @Test
    void deletingTheRampOfAnUnknownGroupIs404UnknownResource() throws Exception {
        mvc.perform(delete("/v1/rooms/nowhere/ramp")).andExpect(status().isNotFound())
            .andExpect(problem("unknown-resource"));
        mvc.perform(delete("/v1/zones/room_1/ramp")).andExpect(status().isNotFound())
            .andExpect(problem("unknown-resource"));
    }

    @Test
    void deletingARampWorksWhileTheBridgeIsOfflineSoItAnswersNoRampAndNeverDeviceOffline() throws Exception {
        service.online(false);
        mvc.perform(delete("/v1/rooms/room_1/ramp")).andExpect(status().isNotFound())
            .andExpect(jsonPath("$.reason").value("no-ramp"));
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
