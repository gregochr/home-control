package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.gregochr.home.sonos.room.StationIds;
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

            assertThat(script.relay.directory.station(StationIds.of(started, null))).isPresent();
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
            playing(script, 2, RelayRig.URI).intent = direct(RelayRig.id());
            playing(script, 3, RelayRig.URI).intent = new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, true, true);
            playing(script, 4, RelayRig.URI).intent = direct(RelayRig.OTHER);
            // A ramp holds the moves back, so that they can be looked at while they wait.
            script.ramp = true;

            script.learning.watch(RelayScript.player(1));
            script.learning.movePending();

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
        script.relay.directory.judged(StationIds.of(RelayRig.id(), null), script.relay.directory.learn(RelayRig.id(),
            RelayRig.URI,
            TrackAddress.of(RelayRig.TRACK).orElseThrow()), Verdict.SUITABLE);
        room.intent = direct(RelayRig.id());
        room.pending = new RelayRoom.Pending(StationIds.of(RelayRig.id(), null), () -> true);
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
                case "commanded" -> room.pending = new RelayRoom.Pending(StationIds.of(RelayRig.id(), null),
                    () -> false);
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
    void aRoomIsMovedAgainUnlessItIsThereOrItsSpeakerWouldNotTakeTheStation(ReloadSpec.Result result) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = waiting(script);
            script.answer(result);

            script.learning.movePending();

            assertThat(script.sent).hasSize(1);
            assertThat(room.pending).isNull();
            script.relay.advance(Duration.ofSeconds(61));

            script.learning.movePending();

            boolean over = Set.of(ReloadSpec.Result.SENT, ReloadSpec.Result.FELL_BACK, ReloadSpec.Result.OWED)
                .contains(result);
            assertThat(script.sent).hasSize(over ? 1 : 2);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"nothing", "noIntent", "relayed", "leftOver", "usedUp", "paused", "otherMedia",
        "cameOff", "unsuitable", "editedSinceItsPlay", "delisted"})
    void aRoomIsDecidedOnFromWhatIsTrueNow(String against) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = waiting(script);
            room.pending = null;
            var directory = script.relay.directory;
            var identity = StationIds.of(RelayRig.id(), null);
            var station = directory.station(identity).orElseThrow();
            switch (against) {
                case "noIntent" -> room.intent = null;
                case "relayed" -> room.intent = new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, true, true);
                case "leftOver" -> room.leftOver = true;
                case "usedUp" -> {
                    room.reloaded();
                    room.reloaded();
                }
                case "paused" -> room.transport = TransportState.PAUSED;
                case "otherMedia" -> room.media = RelayRig.OTHER_URI;
                case "cameOff" -> room.left = station;
                case "unsuitable" -> directory.unsuitable(identity, station);
                case "editedSinceItsPlay" -> directory.judged(identity, directory.learn(RelayRig.id(),
                    RelayRig.OTHER_URI, TrackAddress.of(RelayRig.OTHER_TRACK).orElseThrow()), Verdict.SUITABLE);
                case "delisted" -> script.relay.rig.states.favouritesLoaded(List.of());
                default -> {
                    // The control: with nothing against it, the room is moved.
                }
            }

            script.learning.movePending();

            assertThat(script.sent).hasSize("nothing".equals(against) ? 1 : 0);
        }
    }

    @Test
    void aMemberOfAGroupIsNotMovedOnItsOwn() {
        try (RelayScript script = new RelayScript(1, 2)) {
            waiting(script).intent = null;
            script.relay.rig.sonos.publish(Topologies.grouped(2, 1, 2));
            playing(script, 2, RelayRig.URI).intent = direct(RelayRig.id());

            script.learning.movePending();

            assertThat(script.sent).isEmpty();
        }
    }

    @Test
    void aRoomStillBusyWithEarlierWorkDoesNotKeepAnotherFromReading() {
        try (RelayScript script = new RelayScript(1, 2)) {
            playing(script, 1, RelayRig.URI).startWork();
            playing(script, 2, RelayRig.URI);

            script.learning.watch(RelayScript.player(1));
            assertThat(script.relay.stations).isEmpty();
            script.learning.watch(RelayScript.player(2));

            assertThat(script.relay.stations).hasSize(1);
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
