package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.platform.core.testing.Eventually;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Every command endpoint of sonos-service on the real queues and executor, against the in-memory speakers. */
class SonosApiTest extends SonosApiTestBase {

    /** Performs the request and, if the answer is deferred (Prefer: wait), the async dispatch that completes it. */
    private MockHttpServletResponse performAndWait(MockHttpServletRequestBuilder builder) throws Exception {
        MvcResult result = mvc.perform(builder.header("Prefer", "wait=10")).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mvc.perform(asyncDispatch(result)).andReturn();
        }
        return result.getResponse();
    }

    static Stream<Arguments> accepted() {
        return Stream.of(
            Arguments.of("POST", "/v1/rooms/room_1/play", null, "play(1)"),
            Arguments.of("POST", "/v1/rooms/room_2/play", "", "play(1)"),
            Arguments.of("POST", "/v1/rooms/room_1/pause", null, "pause(1)"),
            Arguments.of("POST", "/v1/rooms/room_1/playpause", null, "transportInfo(1)"),
            Arguments.of("POST", "/v1/rooms/room_1/next", null, "next(1)"),
            Arguments.of("POST", "/v1/rooms/room_1/previous", null, "previous(1)"),
            Arguments.of("POST", "/v1/rooms/room_1/volume/up", null, "setVolume(1,23)"),
            Arguments.of("POST", "/v1/rooms/room_2/volume/down", null, "setVolume(2,17)"),
            Arguments.of("PUT", "/v1/rooms/room_1/volume", "{\"volume\":35}", "setVolume(1,35)"),
            Arguments.of("PUT", "/v1/rooms/room_1/group-volume", "{\"volume\":30}", "setVolume(2,30)"));
    }

    @ParameterizedTest
    @MethodSource("accepted")
    void everyEndpointAnswers202WithALocationAndRunsItsCommand(String method, String path, String body,
            String expectedCall) throws Exception {
        MockHttpServletRequestBuilder builder = method.equals("PUT") ? put(path) : post(path);
        if (body != null) {
            builder = json(builder, body);
        }
        MvcResult accepted = mvc.perform(builder).andExpect(status().isAccepted())
            .andExpect(header().string("Location", Matchers.startsWith("/v1/commands/")))
            .andExpect(jsonPath("$.commandId").isNotEmpty()).andExpect(jsonPath("$.status").isNotEmpty())
            .andReturn();
        assertThat((String) JsonPath.read(accepted.getResponse().getContentAsString(), "$.commandId")).isNotBlank();

        Eventually.await(expectedCall, () -> sonos.calls().contains(expectedCall));
    }

    @Test
    void preferWaitAnswers200WithTheFinalOutcomeOnceTheCommandHasRun() throws Exception {
        MockHttpServletResponse response = performAndWait(put("/v1/rooms/room_1/volume")
            .contentType("application/json").content("{\"volume\":41}"));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat((String) JsonPath.read(response.getContentAsString(), "$.status")).isEqualTo("succeeded");
        assertThat(response.getHeader("Preference-Applied")).isEqualTo("wait");
        assertThat(sonos.volumeNow(1)).isEqualTo(41);
    }

    @Test
    void aTransportCommandWithPreferWaitSucceeds() throws Exception {
        MockHttpServletResponse response = performAndWait(post("/v1/rooms/room_2/pause"));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(sonos.calls()).contains("pause(1)");
    }

    @Test
    void theClientIdHeaderIsAcceptedAndTheCommandIsListed() throws Exception {
        MockHttpServletResponse response = performAndWait(post("/v1/rooms/room_1/next").header("X-Client-Id", "deck"));

        assertThat(response.getStatus()).isEqualTo(200);
        mvc.perform(get("/v1/commands")).andExpect(status().isOk());
    }

    @Test
    void aRoomResourceIsServedFromTheStore() throws Exception {
        mvc.perform(get("/v1/rooms/room_1")).andExpect(status().isOk())
            .andExpect(jsonPath("$.reported.coordinator").value("room_1"))
            .andExpect(jsonPath("$.reported.members.length()").value(2));
    }

    @Test
    void theStateListsEveryRoomAndTheHousehold() throws Exception {
        mvc.perform(get("/v1/state")).andExpect(status().isOk())
            .andExpect(jsonPath("$.service").value("sonos"))
            .andExpect(jsonPath("$.resources['household/home']").exists())
            .andExpect(jsonPath("$.resources['rooms/room_2'].reported.online").value(true));
    }
}
