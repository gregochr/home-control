package org.gregochr.home.hue.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.function.Consumer;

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
import org.gregochr.home.hue.config.StubBeans;
import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.EventProbe;
import org.gregochr.home.platform.web.sse.SubscriberSlots;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Verifies the pact deck-adapter wrote for hue-service (STEP-5, 5c) from the committed {@code pacts/} folder.
 *
 * <p>Every message is made by the running service: a subscriber of the service's own state store, the change a
 * provider state names made through the service's own catalogue or command endpoint, the first event that is the
 * message's (by type, resource and a field of its data, never "the last one"), written by the service's own codec.
 * The one HTTP interaction goes through MockMvc with the real filters, after the state has filled the address's
 * subscriber slots, and the state's teardown gives them back.
 */
@Tag("pact")
@Provider("hue-service")
@au.com.dius.pact.provider.junitsupport.Consumer("deck-adapter")
@PactFolder("${pact.rootDir}")
class HuePactVerificationTest extends HueApiTestBase {

    private static final String ADDRESS = "127.0.0.1";
    private static final String LOUNGE = "rooms/lounge";

    @Autowired
    private StateStore store;

    @Autowired
    private EventCodec codec;

    @Autowired
    private SubscriberSlots slots;

    @BeforeEach
    void chooseTheTarget(PactVerificationContext context) {
        Interaction interaction = context.getInteraction();
        context.setTarget(interaction.isAsynchronousMessage() ? new MessageTestTarget()
            : new Spring7MockMvcTestTarget(mvc));
    }

    @AfterEach
    void everySlotIsGivenBack() {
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
        service.cacheChanged(Fx.changed(named().andThen(sceneActive(308)).andThen(lounge(true, 40.0))));
    }

    @State("room lounge is off")
    void loungeOff() {
        service.cacheChanged(Fx.changed(named().andThen(lounge(false, 40.0))));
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
        return codec.encode(EventProbe.firstMatching(store, () -> { }, EventProbe.snapshot()));
    }

    @PactVerifyProvider("a state event for a room with a pending lighting change")
    String pendingLighting() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> press("/v1/rooms/lounge/on"),
            EventProbe.state(LOUNGE, state -> state.desired() != null && state.desired().containsKey("lighting"))));
    }

    @PactVerifyProvider("a state event for a zone that has gone")
    String zoneGone() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store,
            () -> service.cacheChanged(Fx.changed(named().andThen(Fx.remove(11)))),
            EventProbe.state("zones/guest_room", state -> state.reported() instanceof GoneState gone && gone.gone())));
    }

    @PactVerifyProvider("a failed command event from the deck")
    String failedCommand() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> press("/v1/rooms/lounge/toggle"),
            EventProbe.command(LOUNGE, CommandEventStatus.FAILED, "deck")));
    }

    @PactVerifyProvider("a succeeded command event from the deck")
    String succeededCommand() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> press("/v1/rooms/lounge/toggle"),
            EventProbe.command(LOUNGE, CommandEventStatus.SUCCEEDED, "deck")));
    }

    @PactVerifyProvider("a state event for the bridge going offline")
    String bridgeOffline() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> service.online(false),
            EventProbe.state("bridge/home", state -> state.reported() instanceof ReportsOnline home
                && !home.online())));
    }

    @PactVerifyProvider("an occurrence for a catalogue change")
    String occurrence() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store,
            () -> service.cacheChanged(Fx.changed(named().andThen(Fx.rename(309, "Another Scene")))),
            EventProbe.occurrence("bridge/home")));
    }

    /** The deck presses a button: a command of client {@code deck}, which the service answers with 202. */
    private void press(String path) {
        try {
            mvc.perform(post(path).header("X-Client-Id", "deck")).andExpect(status().isAccepted());
        } catch (Exception e) {
            throw new AssertionError("The press of " + path + " was not accepted", e);
        }
    }

    /** The fixture with the names the pact uses: room lounge, zone guest_room and its scene guest_room_relax. */
    private static Consumer<ArrayNode> named() {
        return Fx.rename(10, "Lounge").andThen(Fx.rename(11, "Guest Room")).andThen(Fx.rename(308, "Relax"));
    }

    private static Consumer<ArrayNode> sceneActive(int number) {
        return data -> ((ObjectNode) Fx.find(data, number).path("status")).put("active", "static");
    }

    private static Consumer<ArrayNode> lounge(boolean on, double brightness) {
        return data -> {
            ObjectNode light = Fx.find(data, 20);
            ((ObjectNode) light.path("on")).put("on", on);
            ((ObjectNode) light.path("dimming")).put("brightness", brightness);
        };
    }
}
