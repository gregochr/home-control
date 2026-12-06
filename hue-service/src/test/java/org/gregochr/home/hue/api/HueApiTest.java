package org.gregochr.home.hue.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Path;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.hue.bridge.Await;
import org.gregochr.home.hue.bridge.BridgeMonitor;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.command.AllOffSpec;
import org.gregochr.home.hue.command.HueSpec;
import org.gregochr.home.hue.command.LightSpec;
import org.gregochr.home.hue.command.OffSpec;
import org.gregochr.home.hue.command.OnSpec;
import org.gregochr.home.hue.command.RecallMode;
import org.gregochr.home.hue.command.RecallSpec;
import org.gregochr.home.hue.command.ToggleSpec;
import org.gregochr.home.hue.config.HueServiceApplication;
import org.gregochr.home.hue.config.StubBeans;
import org.gregochr.home.platform.core.ResourceKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Every command endpoint of hue-service: the 202 and the spec it enqueues, the 400 for each bad body, the 404 for an
 * unknown name, the 503 for an offline bridge, and {@code Prefer: wait}. The executor is a stub that succeeds.
 */
@Tag("spring")
@SpringBootTest(classes = HueServiceApplication.class, properties = {"hue.bridge-ip=127.0.0.1",
    "hue.bridge-id=0000000000000000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(StubBeans.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class HueApiTest {

    private static final Path KEY = StubBeans.keyFile();
    private static final String PROBLEM = "urn:home-control:problem:";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("hue.app-key-file", KEY::toString);
    }

    @MockitoBean
    private BridgeMonitor monitor;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CatalogueService service;

    @BeforeEach
    void bridgeIsUp() {
        StubBeans.RUN.clear();
        service.online(true);
        service.cacheChanged(Fx.view());
    }

    /** Performs the request and, if the answer is deferred (Prefer: wait), the async dispatch that completes it. */
    private MockHttpServletResponse performAndWait(MockHttpServletRequestBuilder builder) throws Exception {
        MvcResult result = mvc.perform(builder).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mvc.perform(asyncDispatch(result)).andReturn();
        }
        return result.getResponse();
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private HueSpec lastRun() {
        assertThat(StubBeans.RUN).isNotEmpty();
        return StubBeans.RUN.get(StubBeans.RUN.size() - 1);
    }

    // ---- 202 and the command each endpoint makes ----

    static Stream<Arguments> accepted() {
        return Stream.of(
            Arguments.of("POST", "/v1/rooms/room_1/on", "{\"transitionMs\":400}", new OnSpec(400)),
            Arguments.of("POST", "/v1/zones/zone_a/on", null, new OnSpec(null)),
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
            Arguments.of("POST", "/v1/bridge/home/all-off", null, new AllOffSpec(null)));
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
        Await.until(() -> StubBeans.RUN.contains(expected), "the stub executor to run " + expected);
        assertThat(lastRun()).isEqualTo(expected);
    }

    // ---- 400 ----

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
            Arguments.of("POST", "/v1/bridge/home/all-off", "{\"transitionMs\":1.5}"));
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
        mvc.perform(json(post("/v1/rooms/room_1/on"), "{not json")).andExpect(status().isBadRequest());
    }

    // ---- 404 ----

    @ParameterizedTest
    @ValueSource(strings = {"/v1/rooms/nowhere/on", "/v1/zones/room_1/off", "/v1/rooms/zone_a/toggle",
        "/v1/rooms/Room%201/on", "/v1/rooms/1room/off", "/v1/scenes/nowhere/recall", "/v1/scenes/Bad%20Key/recall"})
    void anUnknownNameIs404UnknownResource(String path) throws Exception {
        mvc.perform(post(path)).andExpect(status().isNotFound())
            .andExpect(jsonPath("$.type").value(PROBLEM + "unknown-resource"));
        assertThat(StubBeans.RUN).isEmpty();
    }

    @Test
    void anUnknownNameIs404BeforeABadBodyIs400() throws Exception {
        mvc.perform(json(post("/v1/rooms/nowhere/on"), "{\"transitionMs\":-1}")).andExpect(status().isNotFound());
    }

    @Test
    void aLightPutOnAnUnknownRoomIs404() throws Exception {
        mvc.perform(json(put("/v1/rooms/nowhere/light"), "{\"on\":true}")).andExpect(status().isNotFound());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/lights/light_1/on", "/v1/bridge/other/all-off", "/v1/rooms/room_1/dim"})
    void aPathThatIsNoEndpointIs404Problem(String path) throws Exception {
        mvc.perform(post(path)).andExpect(status().isNotFound());
    }

    // ---- 503 ----

    @Test
    void whenTheBridgeIsOfflineEveryCommandIs503DeviceOffline() throws Exception {
        service.online(false);
        for (String path : new String[] {"/v1/rooms/room_1/on", "/v1/zones/zone_a/off", "/v1/rooms/room_1/toggle",
            "/v1/scenes/room_1_scene_1/recall", "/v1/bridge/home/all-off"}) {
            mvc.perform(post(path)).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.type").value(PROBLEM + "device-offline"))
                .andExpect(header().exists("Retry-After"));
        }
        mvc.perform(json(put("/v1/rooms/room_1/light"), "{\"on\":true}")).andExpect(status().isServiceUnavailable());
        assertThat(StubBeans.RUN).isEmpty();
    }

    @Test
    void anOfflineBridgeIs503EvenForANameThatDoesNotExist() throws Exception {
        service.online(false);
        mvc.perform(post("/v1/rooms/nowhere/on")).andExpect(status().isServiceUnavailable());
    }

    // ---- Prefer: wait ----

    @Test
    void preferWaitAnswers200WithTheFinalOutcomeOnceTheCommandHasRun() throws Exception {
        MockHttpServletResponse response = performAndWait(post("/v1/rooms/room_1/on").header("Prefer", "wait=5"));
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat((String) JsonPath.read(response.getContentAsString(), "$.status")).isEqualTo("succeeded");
        assertThat(response.getHeader("Preference-Applied")).isEqualTo("wait");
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
