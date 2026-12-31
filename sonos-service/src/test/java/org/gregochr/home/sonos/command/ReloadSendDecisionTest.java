package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.sonos.config.QueuedReloads;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Every end of a load that failed: what the reload says, whether the room is shown as holding the favourite, and
 * exactly what the speaker was sent.
 */
class ReloadSendDecisionTest {

    private static final CallResult.Refused<Object> REFUSED =
        new CallResult.Refused<>(Refusal.OTHER, 800, Step.PLAY);
    private static final CallResult.TimedOut<Object> TIMED_OUT = new CallResult.TimedOut<>(Step.PLAY);
    private static final String QUEUE = "x-rincon-queue:1";

    private final List<ReloadSpec.Result> results = new CopyOnWriteArrayList<>();

    /** Two favourites of one station, so that the room is named only if the reload marked it as loaded. */
    private static RelayRig twins() {
        RelayRig relay = new RelayRig(SonosRig.of(1), false);
        List<Favourite> listed = List.of(RelayRig.radio(RelayRig.FAVOURITE, "Radio One", RelayRig.URI),
            RelayRig.radio("FV:2/3", "Twin", RelayRig.URI));
        relay.rig.states.favouritesLoaded(listed);
        relay.rig.sonos.favouritesAre(new CallResult.Ok<>(listed));
        return relay;
    }

    private void reload(RelayRig relay, ReloadSpec.Move move) throws Exception {
        ReloadSpec.Target target = new ReloadSpec.Target(RelayRig.id(), RelayRig.ALIAS, RelayRig.URI, null);
        relay.rig.await(new QueuedReloads(relay.rig.queues).enqueue(relay.rig.room(1), new ReloadSpec(
            RelayScript.player(1), target, move, () -> true, relay.rig.relayHook.windows, relay.plays, results::add))
            .orElseThrow());
    }

    private void moveToRelay(RelayRig relay) throws Exception {
        relay.shows(1, TransportState.PLAYING, RelayRig.URI);
        relay.rig.sonos.clearCalls();
        reload(relay, ReloadSpec.Move.toRelay(relay.relayUri(), Set.of(TransportState.PLAYING)));
    }

    /** A reload is noted before it is sent: a favourite has no title, so the stream's is no longer the only one. */
    @Test
    void aReloadThatIsNotAnsweredLeavesTheTitleUnknown() throws Exception {
        try (RelayRig relay = twins()) {
            SonosRig rig = relay.rig;
            relay.shows(1, TransportState.PLAYING, "x-test:before");
            rig.states.playedStream(RelayScript.player(1), "titled", RelayRig.URI);
            relay.shows(1, TransportState.PLAYING, RelayRig.URI);
            assertThat(relay.reported(1).unknown().names()).doesNotContain("streamTitle");
            rig.sonos.failAlways(Step.SET_URI, 1, TIMED_OUT);
            rig.sonos.failAlways(Step.PLAY, 1, TIMED_OUT);

            reload(relay, ReloadSpec.Move.toRelay(relay.relayUri(), Set.of(TransportState.PLAYING)));

            assertThat(relay.reported(1).unknown().names()).contains("streamTitle");
        }
    }

    private static void atPlay(RelayRig relay, int nth, Runnable action) {
        AtomicInteger plays = new AtomicInteger();
        relay.rig.sonos.onCall(call -> {
            if (call.equals("play(1)") && plays.incrementAndGet() == nth) {
                action.run();
            }
        });
    }

    private static void meanwhile(RelayRig relay, String what) {
        switch (what) {
            case "nothing" -> { }
            case "readFails" -> relay.rig.sonos.failAlways(Step.TRANSPORT_INFO, 1, TIMED_OUT);
            case "emptied" -> relay.rig.sonos.loadedOf(1, null, null);
            case "otherMedia" -> relay.rig.sonos.loadedOf(1, QUEUE, null);
            case "noMediaState" -> relay.rig.sonos.transportOf(1, TransportState.NO_MEDIA);
            case "relayAddress" -> relay.rig.sonos.loadedOf(1, relay.relayUri(), null);
            case "relayPlaying" -> {
                relay.rig.sonos.loadedOf(1, relay.relayUri(), null);
                relay.rig.sonos.transportOf(1, TransportState.PLAYING);
            }
            case "relayPaused" -> {
                relay.rig.sonos.loadedOf(1, relay.relayUri(), null);
                relay.rig.sonos.transportOf(1, TransportState.PAUSED);
            }
            default -> relay.rig.sonos.transportOf(1, TransportState.valueOf(what));
        }
    }

    /** Whether the room, reported stopped on the favourite's address, is named: only a load marks it. */
    private static boolean marked(RelayRig relay) {
        relay.rig.sonos.healAll();
        relay.shows(1, TransportState.STOPPED, RelayRig.URI);
        return RelayRig.ALIAS.equals(relay.reported(1).favourite());
    }

    private static List<String> sends(RelayRig relay) {
        return relay.rig.sonos.calls().stream()
            .filter(call -> call.startsWith("load(") || call.equals("play(1)")).toList();
    }

    @ParameterizedTest
    @CsvSource({"PLAYING, SENT, true", "TRANSITIONING, SENT, true", "PAUSED, FELL_BACK, true",
        "noMediaState, OWED, true", "emptied, OWED, true", "readFails, OWED, true", "otherMedia, MOVED_ON, false"})
    void afterASecondPlayThatFailsOnlyAStoppedRoomIsSentMore(String what, ReloadSpec.Result expected,
            boolean loaded) throws Exception {
        try (RelayRig relay = twins()) {
            relay.rig.sonos.failAlways(Step.PLAY, 1, REFUSED);
            atPlay(relay, 2, () -> meanwhile(relay, what));

            moveToRelay(relay);

            assertThat(results).containsExactly(expected);
            assertThat(sends(relay)).containsExactly("load(1,relay,play)", "play(1)", "play(1)");
            assertThat(marked(relay)).isEqualTo(loaded);
        }
    }

    @Test
    void aSecondPlayThatWorksEndsItThere() throws Exception {
        try (RelayRig relay = twins()) {
            relay.rig.sonos.failNext(Step.PLAY, 1, REFUSED);
            // Nothing more is read after it: a read that failed would make a playing room owed.
            atPlay(relay, 2, () -> meanwhile(relay, "readFails"));

            moveToRelay(relay);

            assertThat(results).containsExactly(ReloadSpec.Result.SENT);
            assertThat(sends(relay)).containsExactly("load(1,relay,play)", "play(1)", "play(1)");
            assertThat(marked(relay)).isTrue();
        }
    }

    @Test
    void aRoomPausedAfterTheFirstPlayIsSentNoSecondOne() throws Exception {
        try (RelayRig relay = twins()) {
            relay.rig.sonos.failAlways(Step.PLAY, 1, REFUSED);
            atPlay(relay, 1, () -> meanwhile(relay, "PAUSED"));

            moveToRelay(relay);

            assertThat(results).containsExactly(ReloadSpec.Result.FELL_BACK);
            assertThat(sends(relay)).containsExactly("load(1,relay,play)", "play(1)");
            assertThat(marked(relay)).isTrue();
        }
    }

    @Test
    void theStationThatStartsAfterTheRelayWouldNotIsAFallBack() throws Exception {
        try (RelayRig relay = twins()) {
            relay.rig.sonos.failNext(Step.PLAY, 1, REFUSED);
            relay.rig.sonos.failNext(Step.PLAY, 1, REFUSED);
            atPlay(relay, 3, () -> meanwhile(relay, "readFails"));

            moveToRelay(relay);

            assertThat(results).containsExactly(ReloadSpec.Result.FELL_BACK);
            assertThat(sends(relay)).containsExactly("load(1,relay,play)", "play(1)", "play(1)",
                "load(1,own,play)", "play(1)");
            assertThat(marked(relay)).isTrue();
        }
    }

    @ParameterizedTest
    @CsvSource({"readFails, OWED, true", "emptied, OWED, true", "otherMedia, MOVED_ON, false",
        "relayAddress, OWED, true", "relayPlaying, OWED, true", "relayPaused, FELL_BACK, true",
        "PLAYING, FELL_BACK, true", "TRANSITIONING, FELL_BACK, true", "PAUSED, FELL_BACK, true",
        "nothing, OWED, true"})
    void theStationLoadedAfterTheRelayIsJudgedByWhatTheRoomThenHolds(String what, ReloadSpec.Result expected,
            boolean loaded) throws Exception {
        try (RelayRig relay = twins()) {
            relay.rig.sonos.failAlways(Step.PLAY, 1, REFUSED);
            atPlay(relay, 3, () -> meanwhile(relay, what));

            moveToRelay(relay);

            assertThat(results).containsExactly(expected);
            assertThat(sends(relay)).containsExactly("load(1,relay,play)", "play(1)", "play(1)",
                "load(1,own,play)", "play(1)");
            assertThat(marked(relay)).isEqualTo(loaded);
        }
    }

    @Test
    void aReloadToTheStationThatWillNotPlayLoadsNothingElse() throws Exception {
        try (RelayRig relay = twins()) {
            relay.shows(1, TransportState.STOPPED, relay.relayUri());
            relay.rig.sonos.clearCalls();
            relay.rig.sonos.failAlways(Step.PLAY, 1, REFUSED);

            reload(relay, ReloadSpec.Move.toStation(Set.of(TransportState.STOPPED), Set.of(TransportState.STOPPED)));

            assertThat(results).containsExactly(ReloadSpec.Result.OWED);
            assertThat(sends(relay)).containsExactly("load(1,own,play)", "play(1)", "play(1)");
        }
    }

    @Test
    void aLoadThatWasNotToPlayIsNeverFollowedByAPlay() throws Exception {
        try (RelayRig relay = twins()) {
            relay.shows(1, TransportState.STOPPED, relay.relayUri());
            relay.rig.sonos.clearCalls();
            relay.rig.sonos.failAfterApplying(Step.SET_URI, 1, TIMED_OUT);

            reload(relay, ReloadSpec.Move.toStation(Set.of(TransportState.STOPPED), Set.of()));

            assertThat(results).containsExactly(ReloadSpec.Result.FAILED);
            assertThat(sends(relay)).containsExactly("load(1,own,keep)");
            assertThat(marked(relay)).isFalse();
        }
    }
}
