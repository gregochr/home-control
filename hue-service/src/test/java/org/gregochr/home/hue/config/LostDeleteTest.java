package org.gregochr.home.hue.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.state.Subscriber;
import org.gregochr.home.platform.core.state.SubscriberSink;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * A room or zone deleted on the bridge whose SSE {@code delete} never arrives: the first command finds the bridge
 * answering 404, which starts the wider reconciliation, which removes the group from the cache, so the group reports
 * {@code gone: true} and the next command is refused with 404 at the controller.
 */
@Tag("spring")
@SpringBootTest(classes = HueServiceApplication.class, properties = {"hue.bridge-ip=127.0.0.1",
    "hue.bridge-id=0000000000000000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({WholeAppTest.FakeBridgeBeans.class, StubBeans.Halting.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class LostDeleteTest {

    private static final String RESOURCE = "/clip/v2/resource/";
    private static final String NOT_FOUND = "{\"errors\":[{\"description\":\"resource not found\"}],\"data\":[]}";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("hue.app-key-file", () -> StubBeans.keyFile().toString());
    }

    /** Counts latches down when the service is ready and when a given resource reports {@code gone}. */
    private static final class Watch implements SubscriberSink {

        private final CountDownLatch ready = new CountDownLatch(1);
        private final CountDownLatch gone = new CountDownLatch(1);
        private final CatalogueService service;
        private final String resource;

        Watch(CatalogueService service, String resource) {
            this.service = service;
            this.resource = resource;
        }

        @Override
        public void send(Event event) {
            if (service.ready()) {
                ready.countDown();
            }
            if (resource.equals(event.resource()) && event.data() instanceof ResourceState state
                && state.reported() instanceof GoneState) {
                gone.countDown();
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

    @AfterEach
    void unsubscribe() {
        subscriber.close();
    }

    /** The bridge answers each type's read as the fixture has it, minus the resources with these numbers. */
    private void bridgeLost(int... numbers) {
        for (String type : new String[] {"room", "zone", "device", "light", "grouped_light", "scene"}) {
            JsonNode read = Fx.changedTree(Fx.remove(numbers));
            ArrayNode kept = JsonNodeFactory.instance.arrayNode();
            for (JsonNode resource : read.path("data")) {
                if (type.equals(resource.path("type").asString())) {
                    kept.add(resource);
                }
            }
            ObjectNode response = (ObjectNode) read.deepCopy();
            response.set("data", kept);
            kit.fake().serveAlways(RESOURCE + type, FakeBridge.json(200, response.toString()));
        }
    }

    private MockHttpServletResponse perform(String path) throws Exception {
        MvcResult result = mvc.perform(post(path).header("Prefer", "wait=10").contentType("application/json")
            .content("{}")).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mvc.perform(asyncDispatch(result)).andReturn();
        }
        return result.getResponse();
    }

    private void lostDeleteOf(String resource, String path, int groupedLightId, int... lost)
            throws Exception {
        Watch watch = new Watch(service, resource);
        subscriber = store.subscribe(null, watch);
        assertThat(watch.ready.await(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS)).isTrue();
        bridgeLost(lost);
        kit.fake().enqueueAt(RESOURCE + "grouped_light/" + Fx.id(groupedLightId),
            FakeBridge.json(404, NOT_FOUND));

        String first = perform(path).getContentAsString();

        assertThat(first).as("the command that finds the bridge's 404 fails as unknown")
            .contains("problem:unknown-resource").contains("\"status\":404");
        assertThat(watch.gone.await(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS))
            .as("the wider reconciliation removed %s from the cache", resource).isTrue();
        mvc.perform(get("/v1/state")).andExpect(status().isOk())
            .andExpect(jsonPath("$.resources['" + resource + "'].reported.gone").value(true));
        assertThat(perform(path).getStatus()).as("the next command is refused at the controller").isEqualTo(404);
        assertThat(kit.fake().requestsTo(RESOURCE + "grouped_light/" + Fx.id(groupedLightId)))
            .as("and never reaches the bridge").hasSize(1);
    }

    @Test
    void aRoomDeletedWithItsEventLostBecomesGoneAfterTheFirstCommandsReconciliation() throws Exception {
        lostDeleteOf("rooms/room_1", "/v1/rooms/room_1/on", 20, 10, 20);
    }

    @Test
    void aZoneDeletedWithItsEventLostBecomesGoneAfterTheFirstCommandsReconciliation() throws Exception {
        lostDeleteOf("zones/zone_a", "/v1/zones/zone_a/on", 21, 11, 21);
    }
}
