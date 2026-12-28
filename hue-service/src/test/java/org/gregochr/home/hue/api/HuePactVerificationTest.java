package org.gregochr.home.hue.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.hue.api.HuePactFixtures.lounge;
import static org.gregochr.home.hue.api.HuePactFixtures.named;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import au.com.dius.pact.core.model.Interaction;
import au.com.dius.pact.provider.PactVerifyProvider;
import au.com.dius.pact.provider.junit5.MessageTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.StateChangeAction;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import au.com.dius.pact.provider.spring.spring7.Spring7MockMvcTestTarget;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.hue.config.StubBeans;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.EventProbe;
import org.gregochr.home.platform.core.testing.Ramps;
import org.gregochr.home.platform.web.sse.SubscriberSlots;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Verifies the pact deck-adapter wrote for hue-service (STEP-5, 5c) from the committed {@code pacts/} folder.
 *
 * <p>Every message is made by the running service: a subscriber of the service's own state store, the change a
 * provider state names made through the service's own catalogue or command endpoint, the first event that is the
 * message's (by type, resource, command and a field of its data, never "the last one"), written by the service's own
 * codec. A pending state is held (the stub executor does not finish the command) until the probe has it, because a
 * subscriber's queue replaces a state event with a newer one of the resource, and every test starts and ends with no
 * command in flight, so a late result cannot be taken for the next interaction's event. The one HTTP interaction goes
 * through MockMvc with the real filters, after the state has filled the address's subscriber slots, and the state's
 * teardown gives them back.
 */
@Tag("pact")
@Provider("hue-service")
@au.com.dius.pact.provider.junitsupport.Consumer("deck-adapter")
@PactFolder("${pact.rootDir}")
class HuePactVerificationTest extends HueApiTestBase {

    private static final String ADDRESS = "127.0.0.1";
    private static final String LOUNGE = "rooms/lounge";
    private static final String ZONE = "zones/guest_room";
    private static final String DECK = "deck";
    private static final ResourceId LOUNGE_ID = new ResourceId(HueKinds.SERVICE, HueKinds.ROOMS,
        ResourceKey.of("lounge"));

    @Autowired
    private StateStore store;

    @Autowired
    private EventCodec codec;

    @Autowired
    private SubscriberSlots slots;

    @BeforeEach
    void chooseTheTarget(PactVerificationContext context) {
        EventProbe.awaitNoneInFlight(store);
        Interaction interaction = context.getInteraction();
        context.setTarget(interaction.isAsynchronousMessage() ? new MessageTestTarget()
            : new Spring7MockMvcTestTarget(mvc));
    }

    @AfterEach
    void nothingIsLeftHeldOrInFlight() {
        StubBeans.reset();
        EventProbe.awaitNoneInFlight(store);
        int held = slots.held(ADDRESS);
        for (int i = 0; i < held; i++) {
            slots.release(ADDRESS);
        }
        assertThat(held).as("subscriber slots a state left held").isZero();
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verify(PactVerificationContext context) {
        context.verifyInteraction();
    }

    @State("room lounge is on, zone guest_room shows scene guest_room_relax and the bridge is online")
    void lit() {
        service.cacheChanged(Fx.changed(HuePactFixtures.lit()));
    }

    @State("room lounge is on and a ramp runs on it")
    void loungeRamping() {
        service.cacheChanged(Fx.changed(named().andThen(lounge(true, 40.0))));
    }

    @State("room lounge is on and no ramp runs on it")
    void loungeNotRamping() {
        service.cacheChanged(Fx.changed(named().andThen(lounge(true, 40.0))));
    }

    @State("room lounge is off")
    void loungeOff() {
        service.cacheChanged(Fx.changed(named().andThen(lounge(false, 40.0))));
    }

    @State("zone guest_room has a scene guest_room_relax")
    void zoneWithScene() {
        service.cacheChanged(Fx.changed(named()));
    }

    @State("zone guest_room is on the bridge")
    void zoneThere() {
        service.cacheChanged(Fx.changed(named()));
    }

    @State("room lounge is on the bridge and the bridge stops answering while a command runs")
    void bridgeStopsAnswering() {
        service.cacheChanged(Fx.changed(named()));
        StubBeans.failNextRunWithDeviceOffline();
    }

    @State("room lounge is on the bridge and its next command is dropped as stale")
    void nextCommandStale() {
        service.cacheChanged(Fx.changed(named()));
        StubBeans.dropNextRunAsStale();
    }

    @State("room lounge is on the bridge and the bridge answers commands")
    void bridgeAnswers() {
        service.cacheChanged(Fx.changed(named()));
    }

    @State("the bridge is reachable")
    void bridgeReachable() {
        service.cacheChanged(Fx.changed(named()));
    }

    @State("the bridge's catalogue is known")
    void catalogueKnown() {
        service.cacheChanged(Fx.changed(named()));
    }

    @State("nothing has been heard from the bridge yet")
    void nothingHeard() {
        // the state itself is made with the message, and put back after it
    }

    @State("this address already holds 8 event streams")
    void fullAddress() {
        for (int i = 0; i < SubscriberSlots.PER_ADDRESS; i++) {
            slots.acquire(ADDRESS);
        }
    }

    @State(value = "this address already holds 8 event streams", action = StateChangeAction.TEARDOWN)
    void fullAddressEnded() {
        for (int i = 0; i < SubscriberSlots.PER_ADDRESS; i++) {
            slots.release(ADDRESS);
        }
    }

    @PactVerifyProvider("a snapshot with a lit room, a zone showing a scene and the bridge")
    String snapshot() throws InterruptedException {
        return HuePactArrangements.snapshot(codec, store);
    }

    @PactVerifyProvider("a state event for a room with a pending lighting change")
    String pendingLighting() throws InterruptedException {
        return pending(post("/v1/rooms/lounge/on"), LOUNGE);
    }

    @PactVerifyProvider("a state event for a zone with a pending scene recall")
    String pendingRecall() throws InterruptedException {
        return pending(post("/v1/scenes/guest_room_relax/recall"), ZONE);
    }

    @PactVerifyProvider("a state event for a room with a pending brightness change")
    String pendingBrightness() throws InterruptedException {
        String json = pending(put("/v1/rooms/lounge/light").contentType("application/json")
            .content("{\"brightness\":60}"), LOUNGE);
        // A manual change has no active scene (the deck reads its absence as "the change cleared the scene"), and
        // Pact cannot say a member is absent.
        HuePactFixtures.assertDesiredBrightnessWithoutScene(json);
        return json;
    }

    @PactVerifyProvider("a state event for a room with a pending colour temperature change")
    String pendingMirek() throws InterruptedException {
        return pending(put("/v1/rooms/lounge/light").contentType("application/json").content("{\"mirek\":300}"),
            LOUNGE);
    }

    @PactVerifyProvider("a state event for a bridge the service has not yet tried")
    String bridgeNotYetTried() throws InterruptedException {
        return HuePactArrangements.bridgeNotYetTried(codec, store);
    }

    /**
     * No ramp can be created yet (step 9b1), so the state carries a real {@code RampState} that the test puts in the
     * store, and the service's own codec writes it. The ramp is taken out again before the interaction ends.
     */
    @PactVerifyProvider("a state event for a room with a ramp")
    String ramping() throws InterruptedException {
        try {
            return codec.encode(EventProbe.firstMatching(store,
                () -> store.update(LOUNGE_ID, state -> state.withRamp(Ramps.hue())),
                EventProbe.state(LOUNGE, state -> state.ramp() != null)));
        } finally {
            store.update(LOUNGE_ID, state -> state.withRamp(null));
        }
    }

    @PactVerifyProvider("a state event for a room with no ramp")
    String notRamping() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store,
            () -> service.cacheChanged(Fx.changed(named().andThen(lounge(true, 55.0)))),
            EventProbe.state(LOUNGE, state -> state.ramp() == null && state.pendingCommandId() == null)));
    }

    @PactVerifyProvider("a state event for a zone that has gone")
    String zoneGone() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store,
            () -> service.cacheChanged(Fx.changed(named().andThen(Fx.remove(11)))),
            EventProbe.state(ZONE, HuePactFixtures.gone())));
    }

    @PactVerifyProvider("a failed command event from the deck")
    String failedCommand() throws InterruptedException {
        return finished(CommandEventStatus.FAILED);
    }

    @PactVerifyProvider("a succeeded command event from the deck")
    String succeededCommand() throws InterruptedException {
        return finished(CommandEventStatus.SUCCEEDED);
    }

    @PactVerifyProvider("a dropped-stale command event from the deck")
    String staleCommand() throws InterruptedException {
        return finished(CommandEventStatus.DROPPED_STALE);
    }

    @PactVerifyProvider("a state event for the bridge going offline")
    String bridgeOffline() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> service.online(false),
            EventProbe.state("bridge/home", HuePactFixtures.offline())));
    }

    @PactVerifyProvider("an occurrence for a catalogue change")
    String occurrence() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store,
            () -> service.cacheChanged(Fx.changed(named().andThen(Fx.rename(309, "Another Scene")))),
            EventProbe.occurrence("bridge/home")));
    }

    /**
     * The state a command gives its resource while it is pending: the stub executor holds the command until the
     * probe has the state, and the command is then finished before the next interaction.
     */
    private String pending(MockHttpServletRequestBuilder request, String resource) throws InterruptedException {
        StubBeans.Gate gate = StubBeans.holdNextRun();
        try {
            return codec.encode(EventProbe.firstMatching(store, () -> send(request),
                EventProbe.state(resource, state -> state.desired() != null && state.desired().containsKey("lighting")
                    && state.pendingCommandId() != null)));
        } finally {
            gate.release();
            EventProbe.awaitNoneInFlight(store);
        }
    }

    /** The final event of the one command of the deck on the lounge that the state has arranged an end for. */
    private String finished(CommandEventStatus status) throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> send(post("/v1/rooms/lounge/toggle")),
            EventProbe.command(LOUNGE, "toggle", status, DECK)));
    }

    /** The deck presses a button: a command of client {@code deck}, which the service answers with 202. */
    private void send(MockHttpServletRequestBuilder request) {
        try {
            mvc.perform(request.header("X-Client-Id", DECK)).andExpect(status().isAccepted());
        } catch (Exception e) {
            throw new AssertionError("The press was not accepted", e);
        }
    }
}
