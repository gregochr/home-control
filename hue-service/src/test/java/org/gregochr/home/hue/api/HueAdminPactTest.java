package org.gregochr.home.hue.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.hue.api.HuePactFixtures.gone;
import static org.gregochr.home.hue.api.HuePactFixtures.lounge;
import static org.gregochr.home.hue.api.HuePactFixtures.named;
import static org.gregochr.home.hue.api.HuePactFixtures.sceneActive;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import au.com.dius.pact.provider.spring.spring7.Spring7MockMvcTestTarget;
import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueIds;
import org.gregochr.home.hue.config.StubBeans;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.EventProbe;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.node.ArrayNode;

/**
 * Verifies the pact admin-app wrote for hue-service (STEP-8, 8a) from the committed {@code pacts/} folder: the two
 * reads it makes, answered by the running service over MockMvc with the real filters, from a bridge the provider
 * state arranges through the service's own cache.
 */
@Tag("pact")
@Provider("hue-service")
@au.com.dius.pact.provider.junitsupport.Consumer("admin-app")
@PactFolder("${pact.rootDir}")
class HueAdminPactTest extends HueApiTestBase {

    private static final String CATALOGUE = "the catalogue pins room lounge, a light makes no key, two scenes make the "
        + "same key, a scene has no group and a pin matches nothing";

    @Autowired
    private StateStore store;

    @Autowired
    private CommandQueues queues;

    /** The hold on the stub executor's command that a provider state left running, let go when the test ends. */
    private StubBeans.Gate held;

    @BeforeEach
    void chooseTheTarget(PactVerificationContext context) {
        EventProbe.awaitNoneInFlight(store);
        context.setTarget(new Spring7MockMvcTestTarget(mvc));
    }

    @AfterEach
    void nothingIsLeftInFlight() {
        if (held != null) {
            held.release();
            held = null;
        }
        StubBeans.reset();
        EventProbe.awaitNoneInFlight(store);
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verify(PactVerificationContext context) {
        context.verifyInteraction();
    }

    @State("room lounge is on with a brightness change pending, zone guest_room shows scene guest_room_relax and "
        + "zone bed_zone has gone")
    void pendingChangeSceneShowingAndZoneGone() throws Exception {
        Consumer<ArrayNode> shown = named().andThen(Fx.rename(12, "Bed Zone")).andThen(sceneActive(308))
            .andThen(lounge(true, 40.0));
        service.cacheChanged(Fx.changed(shown));
        service.cacheChanged(Fx.changed(shown.andThen(Fx.remove(12))));
        Eventually.await("the zone to be gone", () -> store.snapshot().get("zones/bed_zone") != null
            && gone().test(store.snapshot().get("zones/bed_zone")));
        // The stub executor holds the command after recording it, so the room stays pending until the test ends
        // (the after-each hook lets it go).
        held = StubBeans.holdNextRun();
        mvc.perform(put("/v1/rooms/lounge/light").contentType("application/json").content("{\"brightness\":60}")
            .header("X-Client-Id", "deck")).andExpect(status().isAccepted());
        Eventually.await("the brightness change to be pending", () -> {
            ResourceState state = store.snapshot().get("rooms/lounge");
            return state != null && state.pendingCommandId() != null && state.desired() != null
                && state.desired().containsKey("lighting");
        });
    }

    /**
     * The catalogue of the 8b pact, seeded through the service's own seams: zone guest_room and light ghost_lamp are
     * pinned in the configuration (see {@link #pins}; the pins belong to the whole class, so in every other state
     * of it the pin on ghost_lamp is also listed as unmatched in the catalogue), light 100 is renamed so that its
     * name makes no key, scene 302 gets scene 301's name so that the two collide, and scene 303 loses its group. The
     * state checks the service's own answer says so.
     */
    @State(CATALOGUE)
    void catalogueWithPinsAndWhatHasNoKey() throws Exception {
        Consumer<ArrayNode> change = named().andThen(Fx.rename(100, "!!!")).andThen(Fx.rename(302, "Scene 1"))
            .andThen(data -> Fx.find(data, 303).remove("group"));
        service.cacheChanged(Fx.changed(change));
        String body = mvc.perform(get("/v1/catalogue").header("X-Client-Id", "admin")).andReturn().getResponse()
            .getContentAsString();
        assertThat(JsonPath.<List<String>>read(body, "$.unresolved[*].reason")).containsExactly("pin-unmatched",
            "no-key", "no-group", "collision", "collision");
        assertThat(JsonPath.<List<Boolean>>read(body, "$.zones[*].pinned")).contains(true);
        int scenes = JsonPath.<Integer>read(body, "$.scenes.length()");
        assertThat(scenes).as("the pact reads scenes, so the state must list some").isPositive();
        assertThat(JsonPath.<List<Object>>read(body, "$.scenes[*].level")).as("every scene carries a level")
            .hasSize(scenes).doesNotContainNull();
    }

    /**
     * The pins of the catalogue state: zone guest_room, and a light that no bridge has. A room is not pinned here:
     * the pins belong to the whole class, and the command states address room room_1 by its derived key.
     */
    @DynamicPropertySource
    static void pins(DynamicPropertyRegistry registry) {
        registry.add("hue.pins.zones.guest_room", () -> HueIds.of(Fx.id(11)));
        registry.add("hue.pins.lights.ghost_lamp", () -> "0000000000000000");
    }

    @State("recent outcomes: a failed command with its problem, a merged command and a succeeded command")
    void aFailedAMergedAndASucceededCommand() throws Exception {
        // Each wait is on the id of the command the step sent, never on "some outcome has this status": the ledger is
        // shared with the other interactions, so a leftover outcome would let the step go on before its own ran.
        String succeeded = accept(post("/v1/rooms/room_1/on"));
        Eventually.await("the first command to succeed", () -> statusOf(succeeded).equals("succeeded"));
        StubBeans.failNextRunWithDeviceOffline();
        String failed = accept(post("/v1/rooms/room_1/off"));
        Eventually.await("the second command to fail", () -> statusOf(failed).equals("failed"));
        // The held command keeps the queue busy, so the next two light changes wait and the first merges into the
        // second.
        held = StubBeans.holdNextRun();
        accept(post("/v1/rooms/room_1/on"));
        // Nothing more is sent until the executor is inside the held command: a light change that arrived while the
        // held "on" was still queued would merge with it, and the worker could take that merged command instead.
        held.awaitEntered();
        // The planner folds the earlier of two adjacent light changes into the later one, so the earlier ends merged.
        String merged = accept(put("/v1/rooms/room_1/light").contentType("application/json")
            .content("{\"brightness\":30}"));
        accept(put("/v1/rooms/room_1/light").contentType("application/json").content("{\"brightness\":50}"));
        Eventually.await("the earlier light change to merge into the later", () -> statusOf(merged).equals("merged"));
    }

    @State("a succeeded command is on record")
    Map<String, Object> aSucceededCommand() throws Exception {
        String id = accept(post("/v1/rooms/room_1/on"));
        Eventually.await("the command to succeed", () -> statusOf(id).equals("succeeded"));
        return Map.of("commandId", id);
    }

    @State("a cancelled ramp command is on record")
    Map<String, Object> aCancelledRamp() throws Exception {
        String id = accept(post("/v1/rooms/room_1/ramp").contentType("application/json")
            .content("{\"rampKey\":\"admin-1\",\"curve\":\"linear\",\"durationMs\":60000,\"from\":10,"
                + "\"to\":80}"));
        CommandId command = CommandId.parse(id).orElseThrow();
        assertThat(queues.outcomes().awaitStarted(command, TestPatience.PATIENCE)
            .get(TestPatience.SECONDS, TimeUnit.SECONDS).installed()).isTrue();
        mvc.perform(delete("/v1/rooms/room_1/ramp")).andExpect(status().isOk());
        Eventually.await("the ramp to end cancelled", () -> statusOf(id).equals("cancelled"));
        return Map.of("commandId", id);
    }

    @State("no command is on record under the id asked for")
    void noCommandUnderTheId() {
        // Nothing to arrange: the id the pact asks for is not one the service ever issued.
    }

    private String accept(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult accepted = mvc.perform(request.header("X-Client-Id", "deck")).andExpect(status().isAccepted())
            .andReturn();
        return JsonPath.read(accepted.getResponse().getContentAsString(), "$.commandId");
    }

    private String statusOf(String id) {
        return read("/v1/commands/" + id, "$.status");
    }

    private <T> T read(String path, String expression) {
        try {
            return JsonPath.read(mvc.perform(get(path)).andReturn().getResponse().getContentAsString(), expression);
        } catch (Exception e) {
            throw new IllegalStateException("The read of " + path + " failed", e);
        }
    }
}
