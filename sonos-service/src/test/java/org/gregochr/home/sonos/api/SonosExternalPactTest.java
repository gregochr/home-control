package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import au.com.dius.pact.provider.PactVerifyProvider;
import au.com.dius.pact.provider.junit5.MessageTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.StateChangeAction;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import au.com.dius.pact.provider.spring.spring7.Spring7MockMvcTestTarget;
import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.command.RampCommands;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.RampState;
import org.gregochr.home.platform.core.testing.EventProbe;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.room.RoomStates;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Verifies the pact liminal wrote for sonos-service (STEP-9, 9d; STEP-9G) from the committed {@code pacts/external}
 * folder: its favourite plays, ramps and other commands, its reads (the command listing among them), the state and
 * snapshot messages, and the command events a ramp ends with. liminal's file is
 * refreshed by its owner and copied here, never edited here (docs/API.md, "External consumers").
 *
 * <p>The calls are answered by the running service over MockMvc on its real queues, executor and ramp runner, against
 * the in-memory speakers. A ramp a state starts is real. The messages are made from the service's own types: a
 * {@code RampState} in the store for the state messages, and a {@link CommandEventData} the store publishes for the
 * command event of a pause that keeps failing, which needs a minute of real time and cannot be waited for. The events
 * of a ramp cancelled by a pause and of one cancelled because its speaker stayed offline are a real ramp's, the second
 * run on a manual clock in its own rig. Every ramp is
 * cancelled after each interaction.
 */
@Tag("pact")
@Provider("sonos-service")
@PactFolder("${pact.rootDir}/external")
class SonosExternalPactTest extends SonosApiTestBase {

    private static final String LOUNGE = "rooms/lounge";
    private static final String LIMINAL = "liminal";
    private static final String RAMP_ID = PactHousehold.RAMP_ID;
    private static final Instant STARTS = Instant.parse("2026-12-14T22:00:00Z");

    @Autowired
    private EventCodec codec;

    @Autowired
    private Clock clock;

    @Autowired
    private RoomStates states;

    @BeforeEach
    void chooseTheTarget(PactVerificationContext context) {
        sonos.clearFailures();
        EventProbe.awaitNoneInFlight(store);
        context.setTarget(context.getInteraction().isAsynchronousMessage() ? new MessageTestTarget()
            : new Spring7MockMvcTestTarget(mvc));
    }

    @AfterEach
    void noRampIsLeftRunning() {
        for (String key : new String[] {"lounge", "bed1"}) {
            var room = PactHousehold.room(key);
            if (queues.ledger().ramp(room).isPresent()) {
                RampCommands.cancel(queues, room, null);
            }
        }
        EventProbe.awaitNoneInFlight(store);
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verify(PactVerificationContext context) {
        context.verifyInteraction();
    }

    @State("room lounge plays and its speaker answers commands")
    void loungeAnswers() {
        playing();
    }

    @State("room bed1 plays, its speaker answers commands, and a sleep ramp started 20 minutes ago")
    Map<String, String> sleepRampStartedAgo() {
        playing();
        return Map.of("startAt", clock.instant().minus(Duration.ofMinutes(20)).toString());
    }

    @State("room lounge plays, its speaker answers commands, and a ramp runs on it")
    void loungeWithARamp() throws Exception {
        playing();
        mvc.perform(post("/v1/rooms/lounge/ramp").header("X-Client-Id", LIMINAL).contentType("application/json")
            .content("{\"rampKey\":\"sleep-9f2c1e\",\"curve\":\"logarithmic\",\"from\":40,\"to\":0,"
                + "\"durationMs\":2100000,\"thenOff\":true}")).andExpect(status().isAccepted());
        // The read of the state the pact makes needs the ramp in the store, not only on the ledger.
        PactArrangements.awaitRoom(store, "lounge", "the ramp to be reported", state -> state.ramp() != null);
        assertThat(queues.ledger().ramp(PactHousehold.room("lounge"))).isPresent();
    }

    @State("room lounge plays and a ramp runs on it")
    void loungeRampRunsInState() {
        playing();
    }

    @State("room lounge plays and a ramp runs on it whose last point failed")
    void loungeRampFailedInState() {
        playing();
    }

    @State("room lounge plays and no ramp runs on it")
    void loungeNoRamp() {
        playing();
    }

    @State("room lounge's ramp ended with the room paused")
    void rampEndedPaused() {
        playing();
    }

    @State("room lounge's ramp failed at its pause")
    void rampFailedAtPause() {
        playing();
    }

    @State("room lounge's ramp was cancelled by a pause command")
    void rampCancelledByPause() {
        playing();
    }

    @State("room lounge's ramp was cancelled when its speaker stayed offline")
    void rampCancelledOffline() {
        playing();
    }

    @State("room lounge plays a track in a group with bed1 and the household is online")
    void playingInAGroup() {
        playing();
    }

    @State("rooms lounge and bed1 answer commands and radio favourite radio_one is listed")
    void radioListed() {
        PactArrangements.apart(sonos, store);
        PactArrangements.listed(sonos, states, PactHousehold.favourites());
    }

    @State("rooms lounge and bed1 answer commands and no favourite is listed under missing_one")
    void missingNotListed() {
        radioListed();
    }

    /** The favourite is listed and has an address to play, but the speaker refuses it, as a signed-out service does. */
    @State("room lounge answers commands and favourite signed_out_one cannot be played")
    void signedOut() {
        PactArrangements.apart(sonos, store);
        PactArrangements.listed(sonos, states, List.of(PactArrangements.radio("FV:2/3", "Signed Out One")));
        PactArrangements.refuseNextPlayAsUnplayable(sonos);
    }

    @State("room bed1's speaker is offline")
    void bed1Offline() {
        PactArrangements.apart(sonos, store);
        PactArrangements.listed(sonos, states, PactHousehold.favourites());
        PactArrangements.online(sonos, store, 2, "bed1", false);
    }

    @State(value = "room bed1's speaker is offline", action = StateChangeAction.TEARDOWN)
    void bed1BackOnline() {
        PactArrangements.online(sonos, store, 2, "bed1", true);
    }

    @State("rooms lounge and bed1 play favourite radio_one as one group, neither muted, and the household is online")
    void favouriteInAGroup() {
        PactArrangements.favouriteInAGroup(sonos, states, store);
    }

    @State("room lounge is muted and can be unmuted")
    void mutedAndUnmutable() {
        playing();
        sonos.muteOf(1, true);
        sonos.report(1, PactHousehold.muted());
        PactHousehold.awaitMuted(store);
    }

    @State("the household's catalogue is known")
    void catalogueKnown() {
        PactArrangements.apart(sonos, store);
        PactArrangements.listed(sonos, states, PactHousehold.favourites());
    }

    @State("a succeeded command is on record")
    Map<String, Object> aSucceededCommand() throws Exception {
        return PactArrangements.succeededCommand(mvc, sonos, store, LIMINAL);
    }

    /** A pause of the lounge by another client than liminal, finished, so that the listing holds it. */
    @State("another client's pause of room lounge is on record")
    void anotherClientPaused() throws Exception {
        playing();
        String id = PactArrangements.accept(mvc, "deck", post("/v1/rooms/lounge/pause"));
        Eventually.await("the pause to succeed", () -> PactArrangements.statusOf(mvc, id).equals("succeeded"));
    }

    @PactVerifyProvider("a snapshot with a playing grouped room and the household")
    String snapshot() throws InterruptedException {
        return PactArrangements.snapshot(codec, store);
    }

    @PactVerifyProvider("a state event for a room with a ramp")
    String ramping() throws InterruptedException {
        return stateWith(rampState(0, null));
    }

    @PactVerifyProvider("a state event for a room with a ramp whose last point failed")
    String rampingWithAFailedPoint() throws InterruptedException {
        return stateWith(rampState(2, new RampState.LastProblem("urn:home-control:problem:device-timeout", null)));
    }

    @PactVerifyProvider("a state event for a room with no ramp")
    String notRamping() throws InterruptedException {
        return codec.encode(EventProbe.firstMatching(store, () -> sonos.report(1, PactHousehold.playingLouder()),
            EventProbe.state(LOUNGE, state -> state.ramp() == null && state.pendingCommandId() == null)));
    }

    @PactVerifyProvider("a succeeded ramp command event")
    String succeededRamp() throws InterruptedException {
        return finished(new CommandEventData(RAMP_ID, "ramp", CommandEventStatus.SUCCEEDED, null, null, null),
            CommandEventStatus.SUCCEEDED);
    }

    @PactVerifyProvider("a failed ramp command event")
    String failedRamp() throws InterruptedException {
        Problem problem = new Problem(ProblemType.DEVICE_TIMEOUT, "Device timeout", "The speaker did not answer",
            Map.of("failedStep", "ramp/pause"));
        return finished(new CommandEventData(RAMP_ID, "ramp", CommandEventStatus.FAILED, null, null, problem),
            CommandEventStatus.FAILED);
    }

    @PactVerifyProvider("a cancelled ramp command event from a pause command")
    String cancelledByPause() throws Exception {
        return codec.encode(RampEvents.cancelledByPause(mvc, store, queues, PactHousehold.room("lounge"), LIMINAL));
    }

    @PactVerifyProvider("a cancelled ramp command event from a speaker that stayed offline")
    String cancelledOffline() throws InterruptedException {
        return codec.encode(RampEvents.cancelledOffline(LIMINAL));
    }

    private void playing() {
        PactArrangements.playingInAGroup(sonos, store);
    }

    private static RampState rampState(int failures, RampState.LastProblem problem) {
        return new RampState(RAMP_ID, "sleep-9f2c1e", "logarithmic", new BigDecimal(40), BigDecimal.ZERO, null, null,
            2_100_000L, STARTS, STARTS.plusSeconds(2100), true, RampState.Phase.RUNNING, failures, problem);
    }

    /** A state event the store publishes for a room that carries the ramp, which is taken out again afterwards. */
    private String stateWith(RampState ramp) throws InterruptedException {
        try {
            return codec.encode(EventProbe.firstMatching(store,
                () -> store.update(PactHousehold.room("lounge"), state -> state.withRamp(ramp)),
                EventProbe.state(LOUNGE, state -> state.ramp() != null)));
        } finally {
            store.update(PactHousehold.room("lounge"), state -> state.withRamp(null));
            EventProbe.awaitNoneInFlight(store);
        }
    }

    private String finished(CommandEventData data, CommandEventStatus status) throws InterruptedException {
        CommandEventData liminal = data.withCaller(LIMINAL, STARTS, STARTS, STARTS.plusSeconds(2100));
        String json = codec.encode(EventProbe.firstMatching(store,
            () -> store.publishCommand(PactHousehold.room("lounge"), liminal),
            EventProbe.command(LOUNGE, "ramp", status, LIMINAL)));
        assertThat(json).contains("\"command\":\"ramp\"");
        return json;
    }
}
