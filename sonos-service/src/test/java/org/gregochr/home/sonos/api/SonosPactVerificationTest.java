package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.EventProbe;
import org.gregochr.home.platform.web.sse.SubscriberSlots;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Verifies the pact deck-adapter wrote for sonos-service (STEP-5, 5c) from the committed {@code pacts/} folder.
 *
 * <p>Every message is made by the running service: a subscriber of the service's own state store, the change a
 * provider state names made through the in-memory speakers or the service's own command endpoints (which run on the
 * real queues and executor), the first event that is the message's (by type, resource and a field of its data, never
 * "the last one"), written by the service's own codec. The one HTTP interaction goes through MockMvc with the real
 * filters, after the state has filled the address's subscriber slots, and the state's teardown gives them back.
 */
@Tag("pact")
@Provider("sonos-service")
@au.com.dius.pact.provider.junitsupport.Consumer("deck-adapter")
@PactFolder("${pact.rootDir}")
class SonosPactVerificationTest extends SonosApiTestBase {

    private static final String ADDRESS = "127.0.0.1";
    private static final String LOUNGE = "rooms/lounge";

    @Autowired
    private EventCodec codec;

    @Autowired
    private SubscriberSlots slots;

    @BeforeEach
    void chooseTheTarget(PactVerificationContext context) {
        sonos.clearFailures();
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

    @State("room lounge plays a track in a group with bed1 and the household is online")
    void playingInAGroup() {
        sonos.publish(PactHousehold.of(true, "Lounge", "Bed1"));
        sonos.report(1, PactHousehold.playing());
    }

    @State("room lounge is in a group with bed1")
    void groupedWithBed1() {
        sonos.publish(PactHousehold.of(true, "Lounge", "Bed1"));
    }

    @State("room bed1 is in the household")
    void bed1IsThere() {
        sonos.publish(PactHousehold.of(true, "Lounge", "Bed1"));
    }

    @State("room lounge plays and its speaker stops answering while a command runs")
    void speakerStopsAnswering() {
        sonos.publish(PactHousehold.of(true, "Lounge", "Bed1"));
        sonos.report(1, PactHousehold.playing());
        sonos.failNext(Step.TRANSPORT_INFO, 1, PactHousehold.silent(Step.TRANSPORT_INFO));
    }

    @State("room lounge plays and its speaker answers commands")
    void speakerAnswers() {
        sonos.publish(PactHousehold.of(true, "Lounge", "Bed1"));
        sonos.report(1, PactHousehold.playing());
    }

    @State("the household's speakers are reachable")
    void speakersReachable() {
        sonos.publish(PactHousehold.of(true, "Lounge", "Bed1"));
    }

    @State("the household's catalogue is known")
    void catalogueKnown() {
        sonos.publish(PactHousehold.of(true, "Lounge", "Bed1"));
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

    @PactVerifyProvider("a snapshot with a playing grouped room and the household")
    String snapshot() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> { }, EventProbe.snapshot()));
    }

    @PactVerifyProvider("a state event for a room with pending volume and grouping")
    String pendingVolumeAndGrouping() throws InterruptedException {
        FakeSonos.Gate gate = sonos.hold(Step.SET_VOLUME, 1);
        try {
            return codec.encode(EventProbe.firstMatching(store, () -> {
                send(put("/v1/rooms/lounge/volume").contentType("application/json").content("{\"volume\":35}"));
                send(post("/v1/rooms/lounge/group").contentType("application/json").content("{\"to\":\"bed1\"}"));
            }, EventProbe.state(LOUNGE, state -> state.desired() != null && state.desired().containsKey("volume")
                && state.desired().containsKey("grouping"))));
        } finally {
            gate.release();
            Eventually.await("the lounge's commands to finish", () -> pendingCommand() == null);
        }
    }

    @PactVerifyProvider("a state event for a room that has gone")
    String roomGone() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> sonos.publish(PactHousehold.of(false, "Lounge")),
            EventProbe.state("rooms/bed1", state -> state.reported() instanceof GoneState gone && gone.gone())));
    }

    @PactVerifyProvider("a failed command event from the deck")
    String failedCommand() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> send(post("/v1/rooms/lounge/playpause")),
            EventProbe.command(LOUNGE, CommandEventStatus.FAILED, "deck")));
    }

    @PactVerifyProvider("a succeeded command event from the deck")
    String succeededCommand() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> send(post("/v1/rooms/lounge/playpause")),
            EventProbe.command(LOUNGE, CommandEventStatus.SUCCEEDED, "deck")));
    }

    @PactVerifyProvider("a state event for the household going offline")
    String householdOffline() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> {
            sonos.statusOf(1, false, false);
            sonos.statusOf(2, false, false);
            sonos.statusChanged(1);
        }, EventProbe.state("household/home", state -> state.reported() instanceof ReportsOnline home
            && !home.online())));
    }

    @PactVerifyProvider("an occurrence for a catalogue change")
    String occurrence() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store,
            () -> sonos.publish(PactHousehold.of(true, "Lounge", "Bed2")),
            EventProbe.occurrence("household/home")));
    }

    /** The deck presses a button: a command of client {@code deck}, which the service answers with 202. */
    private void send(MockHttpServletRequestBuilder request) {
        try {
            mvc.perform(request.header("X-Client-Id", "deck")).andExpect(status().isAccepted());
        } catch (Exception e) {
            throw new AssertionError("The command was not accepted", e);
        }
    }

    private String pendingCommand() {
        try {
            String body = mvc.perform(get("/v1/rooms/lounge")).andReturn().getResponse().getContentAsString();
            return JsonPath.read(body, "$.pendingCommandId");
        } catch (Exception e) {
            throw new AssertionError("The lounge could not be read", e);
        }
    }
}
