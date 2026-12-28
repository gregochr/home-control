package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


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
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.EventProbe;
import org.gregochr.home.platform.core.testing.Ramps;
import org.gregochr.home.platform.web.sse.SubscriberSlots;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.testing.Gate;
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
 * real queues and executor), the first event that is the message's (by type, resource, command and a field of its
 * data, never "the last one"), written by the service's own codec. A pending state is held (a gate on the speaker's
 * call) until the probe has it, because a subscriber's queue replaces a state event with a newer one of the resource,
 * and every test starts and ends with no command in flight, so a late result cannot be taken for the next
 * interaction's event. The one HTTP interaction goes through MockMvc with the real filters, after the state has
 * filled the address's subscriber slots, and the state's teardown gives them back.
 */
@Tag("pact")
@Provider("sonos-service")
@au.com.dius.pact.provider.junitsupport.Consumer("deck-adapter")
@PactFolder("${pact.rootDir}")
class SonosPactVerificationTest extends SonosApiTestBase {

    private static final String ADDRESS = "127.0.0.1";
    private static final String LOUNGE = "rooms/lounge";
    private static final String DECK = "deck";

    @Autowired
    private EventCodec codec;

    @Autowired
    private SubscriberSlots slots;

    @Autowired
    private RoomStates states;

    @BeforeEach
    void chooseTheTarget(PactVerificationContext context) {
        sonos.clearFailures();
        EventProbe.awaitNoneInFlight(store);
        var interaction = context.getInteraction();
        context.setTarget(interaction.isAsynchronousMessage() ? new MessageTestTarget()
            : new Spring7MockMvcTestTarget(mvc));
    }

    @AfterEach
    void nothingIsLeftHeldOrInFlight() {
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

    @State("room lounge plays a track in a group with bed1 and the household is online")
    void playingInAGroup() {
        PactArrangements.playingInAGroup(sonos, store);
    }

    @State("room lounge plays and a ramp runs on it")
    void playingWithARamp() {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
        sonos.report(1, PactHousehold.playing());
    }

    @State("room lounge plays and no ramp runs on it")
    void playingWithNoRamp() {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
        sonos.report(1, PactHousehold.playing());
    }

    @State("room lounge is in a group with bed1")
    void groupedWithBed1() {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
    }

    @State("room bed1 is in the household")
    void bed1IsThere() {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
    }

    @State("room lounge is muted and can be unmuted")
    void mutedAndUnmutable() {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
    }

    @State("room lounge plays a stream started through the service")
    void streamStarted() {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
    }

    @State("room lounge is loaded with a favourite that its speaker reports with other flags")
    void favouriteLoaded() {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
        states.favouritesLoaded(PactHousehold.favourites());
    }

    @State("room lounge is loaded with a music item that its speaker reports")
    void itemLoaded() {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
    }

    @State("room lounge plays a radio station that its speaker reports")
    void stationPlaying() {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
    }

    @State("room lounge plays and its speaker stops answering while a command runs")
    void speakerStopsAnswering() {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
        sonos.report(1, PactHousehold.playing());
        sonos.failNext(Step.TRANSPORT_INFO, 1, PactHousehold.silent(Step.TRANSPORT_INFO));
    }

    @State("room lounge plays and its next command is dropped as stale")
    void nextCommandStale() {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
        sonos.transportOf(1, TransportState.PLAYING);
        sonos.report(1, PactHousehold.playing());
    }

    @State("room lounge plays and its speaker answers commands")
    void speakerAnswers() {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
        sonos.report(1, PactHousehold.playing());
    }

    @State("the household's speakers are reachable")
    void speakersReachable() {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
    }

    @State("the household's catalogue is known")
    void catalogueKnown() {
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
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
        return PactArrangements.snapshot(codec, store);
    }

    @PactVerifyProvider("a state event for a room with pending volume and grouping")
    String pendingVolumeAndGrouping() throws InterruptedException {
        Gate gate = sonos.hold(Step.SET_VOLUME, 1);
        try {
            return codec.encode(EventProbe.firstMatching(store, () -> {
                send(put("/v1/rooms/lounge/volume").contentType("application/json").content("{\"volume\":35}"));
                send(post("/v1/rooms/lounge/group").contentType("application/json").content("{\"to\":\"bed1\"}"));
            }, EventProbe.state(LOUNGE, state -> state.desired() != null && state.desired().containsKey("volume")
                && state.desired().containsKey("grouping"))));
        } finally {
            gate.release();
            EventProbe.awaitNoneInFlight(store);
        }
    }

    /**
     * The speaker reports the room muted, then an unmute is held at the speaker's {@code SetMute} call, so the room
     * is muted as reported and unmuted as desired until the gate is let go.
     */
    @PactVerifyProvider("a state event for a muted room with a pending unmute")
    String mutedWithAPendingUnmute() throws InterruptedException {
        sonos.report(1, PactHousehold.muted());
        PactHousehold.awaitMuted(store);
        Gate gate = sonos.hold(Step.SET_MUTE, 1);
        try {
            return codec.encode(EventProbe.firstMatching(store,
                () -> send(post("/v1/rooms/lounge/unmute")), EventProbe.state(LOUNGE,
                    PactHousehold.mutedWithPendingUnmute())));
        } finally {
            gate.release();
            EventProbe.awaitNoneInFlight(store);
        }
    }

    @PactVerifyProvider("a state event for a room that plays a stream and has no track")
    String streamTitle() throws InterruptedException {
        String json = codec.encode(EventProbe.firstMatching(store, this::startAStream,
            EventProbe.state(LOUNGE, PactHousehold.streaming())));
        PactHousehold.assertNoTrack(json);
        return json;
    }

    @PactVerifyProvider("a state event for a room that is loaded with a favourite")
    String favourite() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> sonos.report(1, PactHousehold.playingFavourite()),
            EventProbe.state(LOUNGE, PactHousehold.favourite())));
    }

    /**
     * No ramp can be created yet (step 9b1), so the state carries a real {@code RampState} that the test puts in the
     * store, and the service's own codec writes it. The ramp is taken out again before the interaction ends.
     */
    @PactVerifyProvider("a state event for a room that is loaded with a music item")
    String musicItem() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> sonos.report(1, PactHousehold.playingItem()),
            EventProbe.state(LOUNGE, PactHousehold.item())));
    }

    @PactVerifyProvider("a state event for a room that plays a radio station as an item")
    String radioStation() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> sonos.report(1, PactHousehold.playingStation()),
            EventProbe.state(LOUNGE, PactHousehold.item())));
    }

    @PactVerifyProvider("a state event for a room with a ramp")
    String ramping() throws InterruptedException {
        try {
            return codec.encode(EventProbe.firstMatching(store,
                () -> store.update(PactHousehold.room("lounge"), state -> state.withRamp(Ramps.sonos())),
                EventProbe.state(LOUNGE, state -> state.ramp() != null)));
        } finally {
            store.update(PactHousehold.room("lounge"), state -> state.withRamp(null));
        }
    }

    @PactVerifyProvider("a state event for a room with no ramp")
    String notRamping() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> sonos.report(1, PactHousehold.playingLouder()),
            EventProbe.state(LOUNGE, state -> state.ramp() == null && state.pendingCommandId() == null)));
    }

    @PactVerifyProvider("a state event for a room that has gone")
    String roomGone() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store,
            () -> PactHousehold.publish(sonos, store, false, "Lounge"),
            EventProbe.state("rooms/bed1", PactHousehold.gone())));
    }

    @PactVerifyProvider("a failed command event from the deck")
    String failedCommand() throws InterruptedException {
        return finished("playpause", CommandEventStatus.FAILED);
    }

    @PactVerifyProvider("a succeeded command event from the deck")
    String succeededCommand() throws InterruptedException {
        return finished("playpause", CommandEventStatus.SUCCEEDED);
    }

    /**
     * A volume write that a newer command of the room's volume family has overtaken ends {@code dropped_stale}
     * without writing. The play/pause in front of it is held at the speaker, a newer command is accepted and recorded
     * as having written the room's volume, and the play/pause is then let go.
     */
    @PactVerifyProvider("a dropped-stale command event from the deck")
    String staleCommand() throws InterruptedException {
        Gate gate = sonos.hold(Step.PAUSE, 1);
        try {
            return codec.encode(EventProbe.firstMatching(store, () -> {
                send(post("/v1/rooms/lounge/playpause"));
                awaitEntered(gate);
                send(put("/v1/rooms/lounge/volume").contentType("application/json").content("{\"volume\":40}"));
                CommandId newer = send(post("/v1/rooms/bed1/volume/up"));
                queues.recordApplied(PactHousehold.room("lounge"), PactHousehold.VOLUME, newer);
                gate.release();
            }, EventProbe.command(LOUNGE, "set-volume", CommandEventStatus.DROPPED_STALE, DECK)));
        } finally {
            gate.release();
            EventProbe.awaitNoneInFlight(store);
        }
    }

    @PactVerifyProvider("a state event for the household going offline")
    String householdOffline() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> {
            sonos.statusOf(1, false, false);
            sonos.statusOf(2, false, false);
            sonos.statusChanged(1);
        }, EventProbe.state("household/home", PactHousehold.offline())));
    }

    @PactVerifyProvider("an occurrence for a catalogue change")
    String occurrence() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store,
            () -> PactHousehold.publish(sonos, store, true, "Lounge", "Bed2"),
            EventProbe.occurrence("household/home")));
    }

    /** The final event of the one command of the deck on the lounge that the state has arranged an end for. */
    private String finished(String command, CommandEventStatus status) throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> send(post("/v1/rooms/lounge/playpause")),
            EventProbe.command(LOUNGE, command, status, DECK)));
    }

    private void startAStream() {
        send(post("/v1/rooms/lounge/stream").contentType("application/json")
            .content("{\"url\":\"http://stream.example.com/a\",\"title\":\"Stream A\"}"));
        Eventually.await("the stream to be started", () -> !sonos.streams().isEmpty());
        sonos.report(1, PactHousehold.playingStream(sonos.streams().get(sonos.streams().size() - 1).uri()));
    }

    private static void awaitEntered(Gate gate) {
        try {
            gate.awaitEntered();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while waiting for the speaker call", e);
        }
    }

    /** The deck presses a button: a command of client {@code deck}, which the service answers with 202. */
    private CommandId send(MockHttpServletRequestBuilder request) {
        try {
            String body = mvc.perform(request.header("X-Client-Id", DECK)).andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
            return CommandId.parse(JsonPath.read(body, "$.commandId")).orElseThrow();
        } catch (Exception e) {
            throw new AssertionError("The command was not accepted", e);
        }
    }
}
