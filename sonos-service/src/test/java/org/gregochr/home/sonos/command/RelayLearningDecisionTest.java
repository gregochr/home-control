package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** When a station is learned, and when a room that plays it directly is moved to the relay. */
class RelayLearningDecisionTest {

    private static final String TWIN = "FV:2/9";

    private static RelayRoom playing(RelayScript script, int player, String media) {
        script.relay.rig.sonos.transportOf(player, TransportState.PLAYING);
        script.relay.rig.sonos.loadedOf(player, media, RelayRig.TRACK);
        RelayRoom room = script.room(player);
        room.media = media;
        room.transport = TransportState.PLAYING;
        return room;
    }

    private static RelayRoom.Intent direct(String favouriteId) {
        return new RelayRoom.Intent(favouriteId, RelayRig.URI, false, true);
    }

    @ParameterizedTest
    @CsvSource({"true, 0", "true, 1", "false, 0"})
    void theStationIsLearnedForTheStartedFavouriteWhereverItStandsInTheList(boolean startedIsTwin, int twinAt) {
        try (RelayScript script = new RelayScript(1)) {
            var listed = RelayRig.radio(RelayRig.FAVOURITE, "Radio One", RelayRig.URI);
            var twin = RelayRig.radio(TWIN, "Twin", RelayRig.URI);
            script.relay.rig.states.favouritesLoaded(twinAt == 0 ? List.of(twin, listed) : List.of(listed, twin));
            String started = startedIsTwin ? org.gregochr.home.sonos.device.FavouriteIds.of(TWIN) : RelayRig.id();
            playing(script, 1, RelayRig.URI).intent = direct(started);

            script.learning.watch(RelayScript.player(1));

            assertThat(script.relay.directory.station(started)).isPresent();
        }
    }

    @ParameterizedTest
    @CsvSource({"x-sonosapi-stream:s2?sid=254", "x-rincon-queue:1"})
    void onlyARadioFavouriteOfTheAddressTheRoomHoldsIsLearned(String media) {
        try (RelayScript script = new RelayScript(1)) {
            script.relay.rig.states.favouritesLoaded(List.of(
                RelayRig.radio(RelayRig.FAVOURITE, "Radio One", RelayRig.URI),
                RelayRig.radio(TWIN, "Queue", "x-rincon-queue:1")));
            playing(script, 1, media);

            script.learning.watch(RelayScript.player(1));

            assertThat(script.relay.stations).isEmpty();
        }
    }

    @Test
    void aFavouriteSavedFromARelayAddressIsNeverLearned() {
        try (RelayScript script = new RelayScript(1)) {
            script.relay.rig.states.favouritesLoaded(List.of(
                RelayRig.radio(TWIN, "Saved", script.relay.relayUri())));
            playing(script, 1, script.relay.relayUri());

            script.learning.watch(RelayScript.player(1));

            assertThat(script.relay.stations).isEmpty();
        }
    }

    @ParameterizedTest
    @EnumSource(value = TransportState.class, names = {"STOPPED", "PAUSED", "TRANSITIONING"})
    void aRoomThatIsNotPlayingIsNotReadForItsStation(TransportState state) {
        try (RelayScript script = new RelayScript(1)) {
            playing(script, 1, RelayRig.URI).transport = state;
            script.relay.rig.sonos.clearCalls();

            script.learning.watch(RelayScript.player(1));

            assertThat(script.relay.rig.sonos.calls()).isEmpty();
        }
    }

    @Test
    void anUnsuitableStationLeavesNoMoveWaiting() {
        try (RelayScript script = new RelayScript(1)) {
            script.relay.onNewStation = station -> station.verdict = Verdict.UNSUITABLE;
            RelayRoom room = playing(script, 1, RelayRig.URI);
            room.intent = direct(RelayRig.id());

            script.learning.watch(RelayScript.player(1));

            assertThat(script.relay.stations).hasSize(1);
            assertThat(room.pending).isNull();
        }
    }

    @Test
    void onlyRoomsPlayingTheFavouriteDirectlyWaitToMoveAndEachOnItsOwnCommands() {
        try (RelayScript script = new RelayScript(1, 2, 3, 4)) {
            playing(script, 1, RelayRig.URI).intent = direct(RelayRig.id());
            script.room(2).intent = direct(RelayRig.id());
            script.room(3).intent = new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, true, true);
            script.room(4).intent = direct(RelayRig.OTHER);

            script.learning.watch(RelayScript.player(1));

            assertThat(script.room(3).pending).isNull();
            assertThat(script.room(4).pending).isNull();
            script.relay.counts.accepted(Set.of(RelayScript.player(2)));
            assertThat(script.room(2).pending.unchanged().getAsBoolean()).isFalse();
            assertThat(script.room(1).pending.unchanged().getAsBoolean()).isTrue();
        }
    }

    /** A room that waits to move to a known station, with everything in favour. */
    private static RelayRoom waiting(RelayScript script) {
        RelayRoom room = playing(script, 1, RelayRig.URI);
        script.relay.directory.judged(RelayRig.id(), script.relay.directory.learn(RelayRig.id(), RelayRig.URI,
            TrackAddress.of(RelayRig.TRACK).orElseThrow()), Verdict.SUITABLE);
        room.intent = direct(RelayRig.id());
        room.pending = new RelayRoom.Pending(RelayRig.id(), () -> true);
        return room;
    }

    @ParameterizedTest
    @ValueSource(strings = {"noIntent", "otherIntent", "paused", "usedUp", "otherMedia", "commanded", "delisted"})
    void aWaitingMoveIsDroppedForAnyOneReason(String why) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = waiting(script);
            switch (why) {
                case "noIntent" -> room.intent = null;
                case "otherIntent" -> room.intent = direct(RelayRig.OTHER);
                case "paused" -> room.transport = TransportState.PAUSED;
                case "usedUp" -> {
                    room.reloaded();
                    room.reloaded();
                }
                case "otherMedia" -> room.media = RelayRig.OTHER_URI;
                case "commanded" -> room.pending = new RelayRoom.Pending(RelayRig.id(), () -> false);
                default -> script.relay.rig.states.favouritesLoaded(List.of());
            }

            script.learning.movePending();

            assertThat(room.pending).isNull();
            assertThat(script.sent).isEmpty();
        }
    }

    @Test
    void aWaitingMoveOfARebufferingRoomIsKeptForWhenItPlays() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = waiting(script);
            room.transport = TransportState.TRANSITIONING;

            script.learning.movePending();

            assertThat(room.pending).isNotNull();
            assertThat(script.sent).isEmpty();
        }
    }

    @ParameterizedTest
    @EnumSource(ReloadSpec.Result.class)
    void aMoveIsKeptOnlyWhenNothingWasLoaded(ReloadSpec.Result result) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = waiting(script);
            script.answer(result);

            script.learning.movePending();

            boolean kept = Set.of(ReloadSpec.Result.SKIPPED, ReloadSpec.Result.FAILED, ReloadSpec.Result.RAMP)
                .contains(result);
            assertThat(script.sent).hasSize(1);
            assertThat(room.pending != null).isEqualTo(kept);
        }
    }

    @Test
    void afterTheGateIsClosedAWaitingMoveIsNotQueued() throws Exception {
        try (RelayScript script = new RelayScript(1)) {
            waiting(script);
            script.relay.plays.close(Duration.ZERO);

            script.learning.movePending();

            assertThat(script.sent).isEmpty();
        }
    }

    @Test
    void aRampOverAnyRoomOfTheGroupIsAskedAboutBeforeAMove() {
        try (RelayScript script = new RelayScript(1, 2)) {
            waiting(script);
            script.relay.rig.sonos.publish(Topologies.grouped(2, 1, 2));
            script.ramp = true;

            script.learning.movePending();

            assertThat(script.rampAsked).containsExactlyInAnyOrder(RelayScript.player(1), RelayScript.player(2));
        }
    }
}
