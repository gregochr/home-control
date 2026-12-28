package org.gregochr.home.hue.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.hue.bridge.AppKey;
import org.gregochr.home.hue.bridge.BridgeEndpoint;
import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.bridge.BridgeLimiter;
import org.gregochr.home.hue.bridge.BridgeSettings;
import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.state.Subscriber;
import org.gregochr.home.platform.core.state.SubscriberSink;
import org.gregochr.home.platform.core.time.ClockWaiter;
import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The whole application, with its real monitor, client, catalogue and executor, against the fake bridge over real
 * TLS: the bridge's certificate is trusted only by its pin, the app key comes from a file in a temp directory, and
 * the clock is the real one. Only the bridge's address, the pin and the limiter's spacing are the test's.
 */
@Tag("spring")
@SpringBootTest(classes = HueServiceApplication.class, properties = {"hue.bridge-ip=127.0.0.1",
    "hue.bridge-id=0000000000000000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({WholeAppTest.FakeBridgeBeans.class, StubBeans.Halting.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WholeAppTest {

    private static final Path KEY = StubBeans.keyFile();

    /** The fake bridge as a bean, so that it outlives the monitor that talks to it and is closed after it. */
    @TestConfiguration(proxyBeanMethods = false)
    static class FakeBridgeBeans {

        @Bean(destroyMethod = "close")
        BridgeKit bridgeKit() throws Exception {
            BridgeKit kit = BridgeKit.start();
            kit.scriptOnline(BridgeKit.fixtureText());
            return kit;
        }

        @Bean
        @Primary
        BridgeSettings fakeSettings(BridgeKit kit) {
            return BridgeSettings.of("127.0.0.1", BridgeKit.BRIDGE_ID, kit.pin());
        }

        @Bean
        @Primary
        BridgeEndpoint fakeEndpoint(BridgeKit kit, AppKey key) {
            return new BridgeEndpoint(kit.fake().base(), key);
        }

        @Bean
        @Primary
        BridgeLimiter freeLimiter(@Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker) {
            return new BridgeLimiter(ticker, new ClockWaiter(), Duration.ZERO, Duration.ZERO);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("hue.app-key-file", KEY::toString);
    }

    /** Counts a latch down when an event arrives and the service is ready to take commands. */
    private static final class ReadySink implements SubscriberSink {

        private final CountDownLatch ready = new CountDownLatch(1);
        private final CatalogueService service;

        ReadySink(CatalogueService service) {
            this.service = service;
        }

        @Override
        public void send(Event event) throws IOException {
            if (service.ready()) {
                ready.countDown();
            }
        }

        @Override
        public void sendHeartbeat(Instant at) {
            // Not interesting.
        }

        @Override
        public void close() {
            // Nothing to release.
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private BridgeKit kit;

    @Autowired
    private StateStore store;

    @Autowired
    private CatalogueService service;

    private Subscriber subscriber;

    @BeforeEach
    void waitUntilTheServiceHasReadTheBridge() throws InterruptedException {
        ReadySink sink = new ReadySink(service);
        subscriber = store.subscribe(null, sink);
        assertThat(sink.ready.await(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS))
            .as("the service came online and read the catalogue").isTrue();
    }

    @AfterEach
    void unsubscribe() {
        subscriber.close();
    }

    private MockHttpServletResponse performAndWait(MockHttpServletRequestBuilder builder) throws Exception {
        var result = mvc.perform(builder).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mvc.perform(asyncDispatch(result)).andReturn();
        }
        return result.getResponse();
    }

    @Test
    void theServiceServesTheCatalogueItReadFromTheBridge() throws Exception {
        mvc.perform(get("/v1/catalogue")).andExpect(status().isOk()).andExpect(jsonPath("$.rooms[0].key")
            .value("room_1")).andExpect(jsonPath("$.zones.length()").value(3))
            .andExpect(jsonPath("$.scenes.length()").value(19)).andExpect(jsonPath("$.lights.length()").value(6));
    }

    @Test
    void theStateShowsTheBridgeOnlineAndEveryGroupWithItsReportedLighting() throws Exception {
        mvc.perform(get("/v1/state")).andExpect(status().isOk())
            .andExpect(jsonPath("$.service").value("hue"))
            .andExpect(jsonPath("$.resources['bridge/home'].reported.online").value(true))
            .andExpect(jsonPath("$.resources['bridge/home'].reported.tlsFailed").value(false))
            .andExpect(jsonPath("$.resources['bridge/home'].reported.keyRejected").value(false))
            .andExpect(jsonPath("$.resources['rooms/room_1'].reported.online").value(true))
            .andExpect(jsonPath("$.resources['rooms/room_1'].reported.on").value(true))
            .andExpect(jsonPath("$.resources['rooms/room_1'].reported.brightness").value(60.0))
            .andExpect(jsonPath("$.resources['zones/zone_a']").exists());
    }

    @Test
    void aCommandReachesTheBridgeAsAPutWithTheKeyFromTheFile() throws Exception {
        String path = "/clip/v2/resource/grouped_light/" + Fx.id(21);
        kit.fake().enqueueAt(path, FakeBridge.json(200, "{\"errors\":[],\"data\":[]}"));

        MockHttpServletResponse response = performAndWait(post("/v1/zones/zone_a/off").header("Prefer", "wait=10")
            .contentType("application/json").content("{\"transitionMs\":300}"));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat((String) JsonPath.read(response.getContentAsString(), "$.status")).isEqualTo("succeeded");
        List<FakeBridge.Recorded> puts = kit.fake().requestsTo(path);
        assertThat(puts).hasSize(1);
        assertThat(puts.get(0).method()).isEqualTo("PUT");
        assertThat(puts.get(0).body()).isEqualTo("{\"on\":{\"on\":false},\"dynamics\":{\"duration\":300}}");
        assertThat(puts.get(0).headers()).containsEntry("hue-application-key", StubBeans.APP_KEY);
    }

    @Test
    void anAllOffReachesTheHomeGroupedLight() throws Exception {
        String path = "/clip/v2/resource/grouped_light/" + Fx.id(24);
        kit.fake().enqueueAt(path, FakeBridge.json(200, "{\"errors\":[],\"data\":[]}"));

        MockHttpServletResponse response = performAndWait(post("/v1/bridge/home/all-off")
            .header("Prefer", "wait=10"));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(kit.fake().requestsTo(path)).hasSize(1);
        assertThat(kit.fake().requestsTo(path).get(0).body()).isEqualTo("{\"on\":{\"on\":false}}");
    }

    @Test
    void aSceneRecallReachesTheScene() throws Exception {
        String path = "/clip/v2/resource/scene/" + Fx.id(301);
        kit.fake().enqueueAt(path, FakeBridge.json(200, "{\"errors\":[],\"data\":[]}"));

        MockHttpServletResponse response = performAndWait(post("/v1/scenes/room_1_scene_1/recall")
            .header("Prefer", "wait=10"));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(kit.fake().requestsTo(path).get(0).body()).isEqualTo("{\"recall\":{\"action\":\"active\"}}");
    }

    @Test
    void aRampOverTlsMakesItsCallsOnTheRealClockAndIsDeletedBeforeItEnds() throws Exception {
        String path = "/clip/v2/resource/grouped_light/" + Fx.id(20);
        kit.fake().serveAlways(path, FakeBridge.json(200, "{\"errors\":[],\"data\":[]}"));

        MockHttpServletResponse started = performAndWait(post("/v1/rooms/room_1/ramp").header("Prefer", "wait=10")
            .contentType("application/json").content("{\"rampKey\":\"tls\",\"curve\":\"linear\",\"from\":10,"
                + "\"to\":40,\"durationMs\":600000}"));

        assertThat(started.getStatus()).as("the ramp started").isEqualTo(202);
        assertThat((String) JsonPath.read(started.getContentAsString(), "$.status")).isEqualTo("running");
        kit.fake().awaitRequestsTo(path, 1);
        FakeBridge.Recorded first = kit.fake().requestsTo(path).get(0);
        assertThat(first.method()).isEqualTo("PUT");
        assertThat(first.headers()).containsEntry("hue-application-key", StubBeans.APP_KEY);
        assertThat(first.body()).contains("\"brightness\"").contains("\"dynamics\"");

        MockHttpServletResponse deleted = performAndWait(delete("/v1/rooms/room_1/ramp"));

        assertThat(deleted.getStatus()).isEqualTo(200);
        assertThat((String) JsonPath.read(deleted.getContentAsString(), "$.status")).isEqualTo("cancelled");
    }

    private JsonNode reportedOf(String resource) throws Exception {
        String state = mvc.perform(get("/v1/state")).andReturn().getResponse().getContentAsString();
        return JsonMapper.builder().build().readTree(state).path("resources").path(resource).path("reported");
    }

    @Test
    void aGroupReportsMirekAsNullWhenNoLitLightShowsOneAndAsTheMeanWhenOneDoes() throws Exception {
        JsonNode none = reportedOf("rooms/room_1");
        assertThat(none.has("mirek")).as("present, not left out").isTrue();
        assertThat(none.get("mirek").isNull()).isTrue();

        service.cacheChanged(Fx.changed(data -> {
            ObjectNode light = Fx.find(data, 100);
            ObjectNode temperature = light.putObject("color_temperature");
            temperature.put("mirek", 301);
            temperature.put("mirek_valid", true);
            Fx.find(data, 101).putObject("on").put("on", true);
        }));

        assertThat(reportedOf("rooms/room_1").get("mirek").asInt()).isEqualTo(334);
    }

    @Test
    void aGroupReportsSnapshotAtAsNullBeforeASnapshotAndAsAnIsoTimeAfterOne() throws Exception {
        JsonNode before = reportedOf("zones/zone_c");
        assertThat(before.has("snapshotAt")).as("present, not left out").isTrue();
        assertThat(before.get("snapshotAt").isNull()).isTrue();
        kit.fake().enqueueAt("/clip/v2/resource/light", FakeBridge.json(200, BridgeKit.fixtureText()));

        MockHttpServletResponse response = performAndWait(post("/v1/zones/zone_c/snapshot")
            .header("Prefer", "wait=10"));

        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode after = reportedOf("zones/zone_c");
        assertThat(after.get("snapshotAt").isString()).isTrue();
        assertThat(Instant.parse(after.get("snapshotAt").asString())).isNotNull();
    }

    @Test
    void theKeyIsNeverInTheStateOrTheCatalogue() throws Exception {
        assertThat(mvc.perform(get("/v1/state")).andReturn().getResponse().getContentAsString())
            .doesNotContain(StubBeans.APP_KEY);
        assertThat(mvc.perform(get("/v1/catalogue")).andReturn().getResponse().getContentAsString())
            .doesNotContain(StubBeans.APP_KEY);
    }
}
