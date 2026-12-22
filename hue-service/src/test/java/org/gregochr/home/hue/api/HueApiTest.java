package org.gregochr.home.hue.api;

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
import org.gregochr.home.hue.command.AllOffSpec;
import org.gregochr.home.hue.command.BrightnessStepSpec;
import org.gregochr.home.hue.command.HueSpec;
import org.gregochr.home.hue.command.LightSpec;
import org.gregochr.home.hue.command.OffSpec;
import org.gregochr.home.hue.command.OnSpec;
import org.gregochr.home.hue.command.RampRequest;
import org.gregochr.home.hue.command.RampSpec;
import org.gregochr.home.hue.command.RecallMode;
import org.gregochr.home.hue.command.RecallSpec;
import org.gregochr.home.hue.command.RestoreSpec;
import org.gregochr.home.hue.command.SnapshotSpec;
import org.gregochr.home.hue.command.ToggleSpec;
import org.gregochr.home.hue.config.StubBeans;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ramp.Curve;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Every command endpoint of hue-service: the 202 and the spec it enqueues, {@code Prefer: wait} and the client id. The
 * errors are in {@link HueApiErrorsTest}. The executor is a stub that succeeds.
 */
class HueApiTest extends HueApiTestBase {

    /** Performs the request and, if the answer is deferred (Prefer: wait), the async dispatch that completes it. */
    private MockHttpServletResponse performAndWait(MockHttpServletRequestBuilder builder) throws Exception {
        MvcResult result = mvc.perform(builder).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mvc.perform(asyncDispatch(result)).andReturn();
        }
        return result.getResponse();
    }

    private static final String RAMP = "\"rampKey\":\"k\",\"curve\":\"linear\",\"durationMs\":60000";

    static Stream<Arguments> accepted() {
        return Stream.of(
            Arguments.of("POST", "/v1/rooms/room_1/on", "{\"transitionMs\":400}", new OnSpec(400)),
            Arguments.of("POST", "/v1/zones/zone_a/on", null, new OnSpec(null)),
            Arguments.of("POST", "/v1/rooms/room_1/brightness/up", null,
                new BrightnessStepSpec(BrightnessStepSpec.Direction.UP, 5, null)),
            Arguments.of("POST", "/v1/zones/zone_a/brightness/up", "{\"step\":100,\"transitionMs\":0}",
                new BrightnessStepSpec(BrightnessStepSpec.Direction.UP, 100, 0)),
            Arguments.of("POST", "/v1/rooms/room_1/brightness/down", "{\"step\":1,\"transitionMs\":800}",
                new BrightnessStepSpec(BrightnessStepSpec.Direction.DOWN, 1, 800)),
            Arguments.of("POST", "/v1/zones/zone_b/brightness/down", "{}",
                new BrightnessStepSpec(BrightnessStepSpec.Direction.DOWN, 5, null)),
            Arguments.of("POST", "/v1/rooms/room_1/off", "{\"transitionMs\":0}", new OffSpec(0)),
            Arguments.of("POST", "/v1/zones/zone_b/off", "", new OffSpec(null)),
            Arguments.of("POST", "/v1/rooms/room_1/toggle", "{}", new ToggleSpec(null)),
            Arguments.of("POST", "/v1/zones/zone_c/toggle", "{\"transitionMs\":250}", new ToggleSpec(250)),
            Arguments.of("PUT", "/v1/rooms/room_1/light", "{\"brightness\":40,\"mirek\":300,\"transitionMs\":900}",
                new LightSpec(null, 40.0, 300, 900)),
            Arguments.of("PUT", "/v1/zones/zone_a/light", "{\"on\":true}", new LightSpec(true, null, null, null)),
            Arguments.of("PUT", "/v1/zones/zone_a/light", "{\"on\":false}", new OffSpec(null)),
            Arguments.of("POST", "/v1/scenes/room_1_scene_1/recall", null,
                new RecallSpec(ResourceKey.of("room_1_scene_1"), RecallMode.ACTIVE, null, null)),
            Arguments.of("POST", "/v1/scenes/zone_a_scene_8/recall",
                "{\"mode\":\"dynamic\",\"brightness\":60,\"transitionMs\":3000}",
                new RecallSpec(ResourceKey.of("zone_a_scene_8"), RecallMode.DYNAMIC, 60.0, 3000)),
            Arguments.of("POST", "/v1/bridge/home/all-off", "{\"transitionMs\":5000}", new AllOffSpec(5000)),
            Arguments.of("POST", "/v1/bridge/home/all-off", null, new AllOffSpec(null)),
            Arguments.of("POST", "/v1/rooms/room_1/ramp", "{" + RAMP + ",\"to\":80}",
                new RampSpec(new RampRequest("k", Curve.LINEAR, null, 80.0, null, null, 60_000, null, false))),
            Arguments.of("POST", "/v1/zones/zone_a/ramp", "{" + RAMP + ",\"from\":0,\"to\":100,\"mirekFrom\":454,"
                + "\"mirekTo\":250,\"thenOff\":true}",
                new RampSpec(new RampRequest("k", Curve.LINEAR, 0.0, 100.0, 454, 250, 60_000, null, true))),
            Arguments.of("POST", "/v1/rooms/room_1/snapshot", null, new SnapshotSpec()),
            Arguments.of("POST", "/v1/zones/zone_a/snapshot", "", new SnapshotSpec()),
            Arguments.of("POST", "/v1/rooms/room_1/snapshot/restore", "{\"transitionMs\":120000}",
                new RestoreSpec(120_000)),
            Arguments.of("POST", "/v1/zones/zone_b/snapshot/restore",
                "{\"positionMs\":5400000,\"durationMs\":5460000}", new RestoreSpec(60_000)),
            Arguments.of("POST", "/v1/zones/zone_c/snapshot/restore", "{\"transitionMs\":9999999}",
                new RestoreSpec(9_999_999)));
    }

    @ParameterizedTest
    @MethodSource("accepted")
    void everyEndpointAnswers202WithALocationAndEnqueuesItsCommand(String method, String path, String body,
            HueSpec expected) throws Exception {
        MockHttpServletRequestBuilder builder = method.equals("PUT") ? put(path) : post(path);
        if (body != null) {
            builder = json(builder, body);
        }
        mvc.perform(builder).andExpect(status().isAccepted())
            .andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/v1/commands/")))
            .andExpect(jsonPath("$.commandId").isNotEmpty()).andExpect(jsonPath("$.status").isNotEmpty());
        awaitRun(expected);
    }

    private void awaitRun(HueSpec expected) throws InterruptedException {
        while (StubBeans.RUN.stream().noneMatch(ran -> withoutAcceptance(ran).equals(expected))) {
            StubBeans.awaitAnotherRun();
        }
        assertThat(withoutAcceptance(lastRun())).isEqualTo(expected);
    }

    /** A command as it was asked for, without the time a ramp was accepted, which a test cannot know beforehand. */
    private static HueSpec withoutAcceptance(HueSpec spec) {
        if (spec instanceof RampSpec ramp) {
            RampRequest r = ramp.request();
            return new RampSpec(new RampRequest(r.rampKey(), r.curve(), r.from(), r.to(), r.mirekFrom(), r.mirekTo(),
                r.durationMs(), r.startAt(), r.thenOff()));
        }
        return spec;
    }

    @Test
    void preferWaitAnswers200WithTheFinalOutcomeOnceTheCommandHasRun() throws Exception {
        MockHttpServletResponse response = performAndWait(post("/v1/rooms/room_1/on").header("Prefer", "wait=5"));
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat((String) JsonPath.read(response.getContentAsString(), "$.status")).isEqualTo("succeeded");
        assertThat(response.getHeader("Preference-Applied")).isEqualTo("wait");
    }

    @Test
    void preferWaitOnARampAnswers202RunningOnceItHasStartedWithPreferenceApplied() throws Exception {
        MockHttpServletResponse response = performAndWait(post("/v1/rooms/room_1/ramp").header("Prefer", "wait=5")
            .contentType("application/json").content("{" + RAMP + ",\"to\":80}"));

        assertThat(response.getStatus()).isEqualTo(202);
        assertThat((String) JsonPath.read(response.getContentAsString(), "$.status")).isEqualTo("running");
        assertThat(response.getHeader("Preference-Applied")).isEqualTo("wait");
        assertThat(response.getHeader("Location")).startsWith("/v1/commands/");
    }

    @Test
    void preferWaitOnAnAllOffAnswers200() throws Exception {
        MockHttpServletResponse response = performAndWait(post("/v1/bridge/home/all-off")
            .header("Prefer", "wait=5"));
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat((String) JsonPath.read(response.getContentAsString(), "$.status")).isEqualTo("succeeded");
    }

    @Test
    void aClientIdHeaderIsKeptOnTheCommand() throws Exception {
        MvcResult accepted = mvc.perform(post("/v1/rooms/room_1/on").header("X-Client-Id", "cinelight"))
            .andExpect(status().isAccepted()).andReturn();
        String id = JsonPath.read(accepted.getResponse().getContentAsString(), "$.commandId");
        awaitRun(new OnSpec(null));
        mvc.perform(get("/v1/commands/" + id)).andExpect(status().isOk());
        mvc.perform(get("/v1/commands").param("client", "cinelight")).andExpect(status().isOk())
            .andExpect(jsonPath("$.commands[?(@.commandId=='" + id + "')]").isNotEmpty());
    }
}
