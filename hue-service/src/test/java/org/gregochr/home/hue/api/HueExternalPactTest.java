package org.gregochr.home.hue.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.hue.api.HuePactFixtures.named;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import au.com.dius.pact.provider.PactVerifyProvider;
import au.com.dius.pact.provider.junit5.MessageTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import au.com.dius.pact.provider.spring.spring7.Spring7MockMvcTestTarget;
import com.jayway.jsonpath.JsonPath;

import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.hue.config.StubBeans;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.RampCommands;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.EventProbe;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.Ramps;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import tools.jackson.databind.node.ObjectNode;

/**
 * Verifies the pacts that consumers outside this repository wrote for hue-service (STEP-9, 9h-pact), from the
 * committed {@code pacts/external} folder: CineLight's and liminal's. Every interaction
 * is answered by the running service over MockMvc with the real filters, from a bridge the provider state arranges
 * through the service's own cache, and a command is run by the stub executor (which succeeds, or fails once as a
 * state asks). The command events of a ramp's cancellations are not scripted: liminal's ramp is posted, run by the
 * service's real queue and watch, and then cancelled, and the event the store publishes is what is checked.
 *
 * <p>The folder is {@code ${pact.rootDir}/external}: Maven sets {@code pact.rootDir} to the repository's
 * {@code pacts} folder, so the path does not depend on the module's working directory. The folder is read whole, so
 * a consumer's file that is lost leaves nothing to verify and fails here (Pact refuses a folder with no pacts), which
 * is why this class does not ignore a missing pact. CI's step that deletes {@code pacts/*.json} does not reach it.
 * An external file is refreshed by its owner: they regenerate it in their repository and copy it here
 * (docs/API.md, "External consumers").
 */
@Tag("pact")
@Provider("hue-service")
@PactFolder("${pact.rootDir}/external")
@Import({StubBeans.class, LiminalPactData.AtTheDuskFade.class})
class HueExternalPactTest extends HueApiTestBase {

    private static final String BRIDGE_ANSWERS = "room lounge is on the bridge and the bridge answers commands";
    private static final String LOUNGE = "rooms/lounge";
    private static final String WAKE_RAMP = "{\"rampKey\":\"wake-7-1765000000\",\"curve\":\"wake\","
        + "\"durationMs\":1800000,\"from\":10,\"to\":60}";
    private static final String DUSK_RAMP = "{\"rampKey\":\"dusk-9f2c1e\",\"curve\":\"cubic\","
        + "\"durationMs\":2100000,\"mirekFrom\":222,\"mirekTo\":500,\"to\":0,\"thenOff\":true}";
    private static final ResourceId LOUNGE_ID = new ResourceId(HueKinds.SERVICE, HueKinds.ROOMS,
        ResourceKey.of("lounge"));
    @Autowired
    private StateStore store;

    @Autowired
    private EventCodec codec;

    @Autowired
    private CommandQueues queues;

    @BeforeEach
    void chooseTheTarget(PactVerificationContext context) {
        EventProbe.awaitNoneInFlight(store);
        context.setTarget(context.getInteraction().isAsynchronousMessage() ? new MessageTestTarget()
            : new Spring7MockMvcTestTarget(mvc));
    }

    @AfterEach
    void nothingIsLeftInFlight() {
        for (String group : new String[] {"lounge", "guest_room"}) {
            ResourceId id = new ResourceId(HueKinds.SERVICE, group.equals("lounge") ? HueKinds.ROOMS
                : HueKinds.ZONES, ResourceKey.of(group));
            if (queues.ledger().ramp(id).isPresent()) {
                RampCommands.cancel(queues, id, null);
            }
        }
        StubBeans.reset();
        EventProbe.awaitNoneInFlight(store);
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verify(PactVerificationContext context) {
        context.verifyInteraction();
    }

    /**
     * The named fixture: room lounge with its scenes {@code lounge_scene_1} to {@code lounge_scene_7}, and the
     * states check that the keys the consumer's pact names are the ones the service derives.
     */
    @State("the bridge's catalogue is known")
    void catalogueKnown() throws Exception {
        service.cacheChanged(Fx.changed(named()));
        String body = mvc.perform(get("/v1/catalogue").header("X-Client-Id", "cinelight")).andReturn().getResponse()
            .getContentAsString();
        assertThat(JsonPath.<List<String>>read(body, "$.scenes[?(@.group=='rooms/lounge')].key"))
            .contains("lounge_scene_1", "lounge_scene_2", "lounge_scene_3");
        assertThat(JsonPath.<List<Object>>read(body, "$.scenes[*].level")).doesNotContainNull();
    }

    @State("room lounge shows scene lounge_scene_1 and the bridge is online")
    void sceneShowing() {
        // The fixture shows scenes 301 and 302 at once, which names no active scene: only 301 stays active.
        service.cacheChanged(Fx.changed(named().andThen(data ->
            ((ObjectNode) Fx.find(data, 302).path("status")).put("active", "inactive"))));
    }

    @State(BRIDGE_ANSWERS)
    void bridgeAnswers() {
        service.cacheChanged(Fx.changed(named()));
    }

    @State("room lounge has a snapshot")
    void hasSnapshot() {
        service.cacheChanged(Fx.changed(named()));
    }

    @State("room lounge has no snapshot")
    void hasNoSnapshot() {
        service.cacheChanged(Fx.changed(named()));
        StubBeans.failNextRunWithNoSnapshot();
    }

    @State("room lounge has no ramp")
    void hasNoRamp() {
        service.cacheChanged(Fx.changed(named()));
    }

    @State("room lounge has a ramp wake-7-1765000000 that liminal started")
    void liminalStartedAWake() throws Exception {
        service.cacheChanged(Fx.changed(named()));
        postRamp("/v1/rooms/lounge/ramp", WAKE_RAMP);
    }

    @State("room lounge is on the bridge, the bridge answers commands, and a dusk fade runs on it")
    void duskRunning() throws Exception {
        service.cacheChanged(Fx.changed(named()));
        postRamp("/v1/rooms/lounge/ramp", DUSK_RAMP);
        // The read of the state the pact makes needs the ramp in the store, not only installed on the queue.
        Eventually.await("the ramp to be reported",
            () -> store.snapshot().get(LOUNGE).ramp() != null);
    }

    @State("zone guest_room is on the bridge, the bridge answers commands, and a dusk fade started 20 minutes ago")
    Map<String, Object> duskStartedTwentyMinutesAgo() {
        service.cacheChanged(Fx.changed(named()));
        return Map.of("startAt", LiminalPactData.STARTS.toString());
    }

    @State({"room lounge is on and a ramp runs on it whose last point failed",
        "room lounge is on and a ramp runs on it",
        "room lounge is on and no ramp runs on it"})
    void loungeOn() {
        service.cacheChanged(Fx.changed(named().andThen(HuePactFixtures.lounge(true, 40.0))));
    }

    @State({"room lounge's ramp ended with the lights off", "room lounge's ramp failed at its end",
        "room lounge's ramp was cancelled by a change from outside",
        "room lounge's ramp was cancelled by a later lighting command"})
    void loungeRampEnded() {
        service.cacheChanged(Fx.changed(named()));
    }

    @State("room lounge is on, zone guest_room shows scene guest_room_relax and the bridge is online")
    void litWithAScene() {
        service.cacheChanged(Fx.changed(HuePactFixtures.lit()));
    }

    @State("a succeeded command is on record")
    Map<String, Object> aSucceededCommand() throws Exception {
        service.cacheChanged(Fx.changed(named()));
        return HuePactArrangements.succeededCommand(mvc, LiminalPactData.LIMINAL,
            json(put("/v1/rooms/lounge/light"), "{\"brightness\":40}"));
    }

    @PactVerifyProvider("a snapshot with a lit room, a zone showing a scene and the bridge")
    String snapshot() throws InterruptedException {
        return HuePactArrangements.snapshot(codec, store);
    }

    /** A message is the state of a room whose ramp the test puts in the store, written by the service's own codec. */
    @PactVerifyProvider("a state event for a room with a ramp")
    String ramping() throws InterruptedException {
        return codec.encode(RampEvents.withRamp(store, LOUNGE_ID, Ramps.hue()));
    }

    @PactVerifyProvider("a state event for a room with a ramp whose last point failed")
    String rampingWithAFailedPoint() throws InterruptedException {
        return codec.encode(RampEvents.withRamp(store, LOUNGE_ID, LiminalPactData.rampWithAFailedPoint()));
    }

    @PactVerifyProvider("a state event for a room with no ramp")
    String notRamping() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store,
            () -> service.cacheChanged(Fx.changed(named().andThen(HuePactFixtures.lounge(true, 55.0)))),
            EventProbe.state(LOUNGE, state -> state.ramp() == null && state.pendingCommandId() == null)));
    }

    @PactVerifyProvider("a succeeded ramp command event")
    String rampSucceeded() throws InterruptedException {
        return rampCommand(LiminalPactData.succeeded());
    }

    @PactVerifyProvider("a failed ramp command event")
    String rampFailed() throws InterruptedException {
        return rampCommand(LiminalPactData.failed());
    }

    @PactVerifyProvider("a cancelled ramp command event from a change made outside the service")
    String rampCancelledOutside() throws Exception {
        return realCancellation(CancelReason.EXTERNAL_CHANGE, () -> service.cacheChanged(Fx.changed(named().andThen(
            HuePactFixtures.lounge(true, 100.0)))));
    }

    @PactVerifyProvider("a cancelled ramp command event from a later lighting command")
    String rampCancelledByLaterCommand() throws Exception {
        return realCancellation(CancelReason.OVERRIDDEN, () -> {
            try {
                mvc.perform(post("/v1/rooms/lounge/off").header("X-Client-Id", "cinelight"))
                    .andExpect(status().isAccepted());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    /**
     * The command event of a real ramp that liminal posted and something then cancelled for the given reason: the
     * service's own queue and watch make it, and the test only causes the cancellation.
     */
    private String realCancellation(CancelReason reason, Runnable cause) throws Exception {
        service.cacheChanged(Fx.changed(named().andThen(HuePactFixtures.lounge(true, 0.0))));
        CommandId ramp = postRamp("/v1/rooms/lounge/ramp", DUSK_RAMP);
        return codec.encode(RampEvents.cancellation(store, queues, LOUNGE_ID, ramp, reason, cause));
    }

    /** The command event of the ramp on the lounge, which the test publishes through the store as the queue does. */
    private String rampCommand(CommandEventData data) throws InterruptedException {
        return codec.encode(RampEvents.published(store, LOUNGE_ID, data));
    }

    /** Posts a ramp as liminal does, and waits until the queue has installed it. */
    private CommandId postRamp(String path, String body) throws Exception {
        var accepted = mvc.perform(json(post(path), body).header("X-Client-Id", LiminalPactData.LIMINAL))
            .andExpect(status().isAccepted()).andReturn();
        CommandId id = CommandId.parse(JsonPath.<String>read(accepted.getResponse().getContentAsString(),
            "$.commandId")).orElseThrow();
        assertThat(queues.outcomes().awaitStarted(id, TestPatience.PATIENCE)
            .get(TestPatience.SECONDS, TimeUnit.SECONDS).installed()).isTrue();
        return id;
    }

    @State("the bridge is offline")
    void bridgeOffline() {
        service.cacheChanged(Fx.changed(named()));
        service.online(false);
    }
}
