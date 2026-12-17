package org.gregochr.home.sonos.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.StateChangeAction;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import au.com.dius.pact.provider.spring.spring7.Spring7MockMvcTestTarget;
import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.testing.EventProbe;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Gate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Verifies the pact admin-app wrote for sonos-service (STEP-8, 8a) from the committed {@code pacts/} folder: the two
 * reads it makes, answered by the running service over MockMvc with the real filters, from a household the provider
 * state arranges through the in-memory speakers. The state of the rooms is arranged in full: a room playing a
 * favourite with a volume change held at its speaker (so it has a desired state and a pending command), a room playing
 * a stream, a sleeper and a room that has gone.
 */
@Tag("pact")
@Provider("sonos-service")
@au.com.dius.pact.provider.junitsupport.Consumer("admin-app")
@PactFolder("${pact.rootDir}")
class SonosAdminPactTest extends SonosApiTestBase {

    private static final String CATALOGUE = "the catalogue pins a room and a favourite, two rooms make the same key, "
        + "a room and a favourite make none, a pin and a room setting match nothing, and two households are found";

    private static final String ART = "favourite radio_one has art";

    private static final String NO_ART = "favourite quiet_one has no art";

    private static final String ROOMS = "room lounge plays favourite radio_one in a group with bed1 with a volume "
        + "change pending, room kitchen plays a stream, room guest_room sleeps and room study has gone";

    @Autowired
    private RoomStates states;

    /** The volume change held at the lounge's speaker while the interaction is verified. */
    private Gate held;

    @BeforeEach
    void chooseTheTarget(PactVerificationContext context) {
        sonos.clearFailures();
        EventProbe.awaitNoneInFlight(store);
        context.setTarget(new Spring7MockMvcTestTarget(mvc));
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verify(PactVerificationContext context) {
        context.verifyInteraction();
    }

    private static Predicate<ResourceState> room(Predicate<RoomState> test) {
        return state -> state.reported() instanceof RoomState room && test.test(room);
    }

    private void awaitRoom(String key, String what, Predicate<ResourceState> test) {
        Eventually.await(what, () -> {
            ResourceState state = store.snapshot().get("rooms/" + key);
            return state != null && test.test(state);
        });
    }

    @State(ROOMS)
    void roomsInTheirStates() throws Exception {
        List<Favourite> listed = List.of(PactArt.radioOneWithArt());
        sonos.favouritesAre(new CallResult.Ok<>(listed));
        PactHousehold.publishGroupOf(sonos, store, 2, "Lounge", "Bed1", "Kitchen", "Guest Room", "Study");
        states.favouritesLoaded(listed);
        sonos.report(1, PactArt.playingWithArt());
        PactHousehold.publishWithASleeper(sonos, store, 2, "guest_room", "Lounge", "Bed1", "Kitchen");
        awaitRoom("study", "the study to be gone", state -> PactHousehold.gone().test(state));
        awaitRoom("lounge", "the lounge to be playing its favourite", room(
            lounge -> "PLAYING".equals(lounge.playback()) && "radio_one".equals(lounge.favourite())));

        mvcAccepted(post("/v1/rooms/kitchen/stream").contentType("application/json")
            .content("{\"url\":\"http://stream.example.com/a\",\"title\":\"Stream A\"}"));
        Eventually.await("the stream to be started", () -> !sonos.streams().isEmpty());
        sonos.report(3, PactHousehold.playingStream(sonos.streams().get(sonos.streams().size() - 1).uri()));
        awaitRoom("kitchen", "the kitchen to be playing its stream", room(
            kitchen -> "PLAYING".equals(kitchen.playback()) && kitchen.streamTitle() != null));

        held = sonos.hold(Step.SET_VOLUME, 1);
        mvcAccepted(put("/v1/rooms/lounge/volume").contentType("application/json").content("{\"volume\":35}"));
        awaitRoom("lounge", "the volume change to be pending", state -> state.pendingCommandId() != null
            && state.desired() != null && state.desired().containsKey("volume"));
    }

    @State(value = ROOMS, action = StateChangeAction.TEARDOWN)
    void roomsAreLetGo() {
        if (held != null) {
            held.release();
            held = null;
        }
        EventProbe.awaitNoneInFlight(store);
    }

    /**
     * The catalogue of the 8b pact, seeded through the service's own seams: pins and a room setting in the
     * configuration (see {@link #pins}), the favourites list and the household the fake speakers report, and room
     * names that make the same key (two "Den") or none ("!!!"). The state waits until the service's own catalogue
     * says all of it, so what the pact verifies is what a client would read.
     */
    @State(CATALOGUE)
    void catalogueWithPinsAndWhatHasNoKey() throws Exception {
        List<Favourite> listed = List.of(PactArt.radioOneWithArt(),
            PactHousehold.instantPlay("FV:2/2", "!!!", "x-sonosapi-stream:2"));
        sonos.favouritesAre(new CallResult.Ok<>(listed));
        PactHousehold.twoHouseholds(sonos);
        PactHousehold.publishWithoutWaiting(sonos, "Lounge", "Bed1", "Den", "Den", "!!!");
        states.favouritesLoaded(listed);
        Eventually.await("the catalogue to say what the pact needs", () -> {
            try {
                String body = mvc.perform(get("/v1/catalogue").header("X-Client-Id", "admin")).andReturn().getResponse()
                    .getContentAsString();
                return JsonPath.<Integer>read(body, "$.unresolved.length()") == 6
                    && JsonPath.<Integer>read(body, "$.rooms.length()") == 2
                    && JsonPath.<Integer>read(body, "$.favourites.length()") == 1
                    && JsonPath.<String>read(body, "$.favourites[0].art") != null
                    && JsonPath.<Integer>read(body, "$.households.length()") == 2;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    /**
     * What the configuration holds for the catalogue state: bed1 and radio_one are pinned (the same keys their names
     * make), and a room pin and a per-room volume cap name nothing that exists. These properties belong to the whole
     * class, so in every other state of it the unmatched pin and the cap are also listed as unresolved.
     */
    @DynamicPropertySource
    static void pins(DynamicPropertyRegistry registry) {
        registry.add("sonos.pins.rooms.bed1", () -> FakeIds.player(2).hashed());
        registry.add("sonos.pins.rooms.attic", () -> "0000000000000000");
        registry.add("sonos.pins.favourites.radio_one", () -> FavouriteIds.of("FV:2/1"));
        registry.add("sonos.max-volume-per-room.ghost_room", () -> "40");
    }

    /** The favourite carries an art reference, and the fake speakers hold a 1 by 1 JPEG made now for it. */
    @State(ART)
    void aFavouriteWithArt() throws IOException {
        PactArt.favouriteWithArt(sonos, store, states);
    }

    @State(NO_ART)
    void aFavouriteWithoutArt() {
        PactArt.favouriteWithoutArt(sonos, store, states);
    }

    private static final String LEDGER = "recent outcomes: a failed command with its problem, a merged command and a "
        + "succeeded command";

    @State(LEDGER)
    void aFailedAMergedAndASucceededCommand() throws Exception {
        // Each wait is on the id of the command the step sent, never on "some outcome has this status": the ledger is
        // shared with the other interactions, so a leftover outcome would let the step go on before its own ran.
        householdWithTheLoungeKnown();
        String succeeded = accept(put("/v1/rooms/lounge/volume").contentType("application/json")
            .content("{\"volume\":20}"));
        Eventually.await("the first command to succeed", () -> statusOf(succeeded).equals("succeeded"));
        sonos.failNext(Step.SET_VOLUME, 1, new CallResult.TimedOut<>(Step.SET_VOLUME, true));
        String failed = accept(put("/v1/rooms/lounge/volume").contentType("application/json")
            .content("{\"volume\":25}"));
        Eventually.await("the second command to fail", () -> statusOf(failed).equals("failed"));
        // The held change keeps the queue busy, so the next two steps wait and the first merges into the second.
        held = sonos.hold(Step.SET_VOLUME, 1);
        accept(put("/v1/rooms/lounge/volume").contentType("application/json").content("{\"volume\":30}"));
        // Nothing more is sent until the volume write is waiting at the gate, so both steps queue behind it.
        held.awaitEntered();
        // The planner folds the earlier of two adjacent steps into the later one, so the earlier ends merged.
        String merged = accept(post("/v1/rooms/lounge/volume/up"));
        accept(post("/v1/rooms/lounge/volume/up"));
        Eventually.await("the earlier step to merge into the later", () -> statusOf(merged).equals("merged"));
    }

    @State(value = LEDGER, action = StateChangeAction.TEARDOWN)
    void theHeldChangeIsLetGo() {
        roomsAreLetGo();
    }

    @State("a succeeded command is on record")
    Map<String, Object> aSucceededCommand() throws Exception {
        householdWithTheLoungeKnown();
        String id = accept(put("/v1/rooms/lounge/volume").contentType("application/json").content("{\"volume\":20}"));
        Eventually.await("the command to succeed", () -> statusOf(id).equals("succeeded"));
        return Map.of("commandId", id);
    }

    @State("a cancelled ramp command is on record")
    Map<String, Object> aCancelledRamp() throws Exception {
        householdWithTheLoungeKnown();
        String id = accept(post("/v1/rooms/lounge/ramp").contentType("application/json")
            .content("{\"rampKey\":\"admin-1\",\"curve\":\"linear\",\"durationMs\":60000,\"from\":10,"
                + "\"to\":80}"));
        PactRamps.pauseOnceInstalled(mvc, queues, id, "/v1/rooms/lounge/pause");
        Eventually.await("the ramp to end cancelled", () -> statusOf(id).equals("cancelled"));
        return Map.of("commandId", id);
    }

    @State("no command is on record under the id asked for")
    void noCommandUnderTheId() {
        // Nothing to arrange: the id the pact asks for is not one the service ever issued.
    }

    private void householdWithTheLoungeKnown() {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
        sonos.report(1, PactHousehold.playing());
        awaitRoom("lounge", "the lounge to be playing", room(lounge -> "PLAYING".equals(lounge.playback())));
    }

    /** A command of client {@code deck}, which the service answers with 202. */
    private void mvcAccepted(MockHttpServletRequestBuilder request) throws Exception {
        accept(request);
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
