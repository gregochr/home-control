package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.StationId;
import org.gregochr.home.sonos.testing.FakeStation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** What each decision about a room turns on, stated one condition at a time. */
class RelayConditionsTest {

    private static final String OTHER = "x-sonosapi-stream:s902?sid=254&sn=1";

    private static StationId identity(RelayScript script) {
        return script.relay.directory.identity(RelayRig.id(), RelayRig.URI);
    }

    private static RelayStation learned(RelayScript script) {
        var directory = script.relay.directory;
        script.relay.listed();
        directory.listed(script.relay.rig.states.catalogue().favourites());
        var station = directory.learn(RelayRig.id(), RelayRig.URI,
            new StationAddress("https://stream.example.com/one"));
        directory.judged(identity(script), station, Verdict.SUITABLE);
        return station;
    }

    /** Room 1 plays directly what this service played there, and its station is ready. */
    private static RelayRoom direct(RelayScript script) {
        learned(script);
        script.relay.rig.sonos.transportOf(1, TransportState.PLAYING);
        script.relay.rig.sonos.loadedOf(1, RelayRig.URI, RelayRig.TRACK);
        RelayRoom room = script.room(1);
        room.media = RelayRig.URI;
        room.transport = TransportState.PLAYING;
        room.intent = new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, false, true);
        return room;
    }

    private static RelayRoom.Pending noted(RelayScript script) {
        return new RelayRoom.Pending(identity(script), () -> true);
    }

    private static void directReloads(RelayRoom room) {
        room.reloaded();
        room.reloaded();
        room.reloaded();
    }

    @Test
    void aStationLearnedAgainLetsOnlyItsOwnRoomsBeMovedToItAgain() {
        try (RelayScript script = new RelayScript(1, 2, 3, 4)) {
            var relay = script.relay;
            relay.listed();
            relay.rig.sonos.transportOf(1, TransportState.PLAYING);
            relay.rig.sonos.loadedOf(1, RelayRig.URI, RelayRig.TRACK);
            script.room(1).media = RelayRig.URI;
            script.room(1).transport = TransportState.PLAYING;
            var came = new FakeStation(new StationAddress("https://stream.example.com/old"));
            script.room(2).intent = new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, false, true);
            script.room(3).intent = new RelayRoom.Intent("another", OTHER, false, true);
            List.of(2, 3, 4).forEach(number -> script.room(number).left = came);

            script.learning.watch(RelayScript.player(1));

            assertThat(script.room(2).left).isNull();
            assertThat(script.room(3).left).isSameAs(came);
            assertThat(script.room(4).left).isSameAs(came);
        }
    }

    /** What the change is for, a note ending between two reads of it, is not reproduced: there is only one read now. */
    @ParameterizedTest
    @ValueSource(strings = {"no note", "another station", "the same station"})
    void onlyARoomPlayingTheStationLearnedAgainForgetsThatItCameOff(String note) {
        try (RelayScript script = new RelayScript(1)) {
            RelayStation came = learned(script);
            RelayRoom room = script.room(1);
            room.intent = switch (note) {
                case "no note" -> null;
                case "another station" -> new RelayRoom.Intent("another", OTHER, false, true);
                default -> new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, false, true);
            };
            room.leftOff(came);

            room.learnedAgain(identity(script));

            assertThat(room.left).isSameAs("the same station".equals(note) ? null : came);
        }
    }

    @Test
    void aStationThatCannotBeRelayedLetsNoRoomBeMovedAgain() {
        try (RelayScript script = new RelayScript(1, 2)) {
            var relay = script.relay;
            relay.listed();
            relay.rig.sonos.transportOf(1, TransportState.PLAYING);
            relay.rig.sonos.loadedOf(1, RelayRig.URI, RelayRig.TRACK);
            script.room(1).media = RelayRig.URI;
            script.room(1).transport = TransportState.PLAYING;
            var came = new FakeStation(new StationAddress("https://stream.example.com/old"));
            script.room(2).intent = new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, false, true);
            script.room(2).left = came;
            relay.onNewStation = station -> station.verdict = Verdict.UNSUITABLE;

            script.learning.watch(RelayScript.player(1));

            assertThat(script.room(2).left).isSameAs(came);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"busy", "working", "left over", "came off it", "its address changed", "moved already",
        "not what was played", "transitioning"})
    void noMoveIsNotedForARoomThatCannotTakeOne(String why) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = direct(script);
            // A ramp holds back whatever is noted, so that it can be seen.
            script.ramp = true;
            switch (why) {
                case "busy" -> room.claim();
                case "working" -> room.startWork();
                case "left over" -> room.leftOver = true;
                case "came off it" -> room.left = script.relay.directory.station(identity(script)).orElseThrow();
                case "its address changed" -> {
                    script.relay.rig.states.favouritesLoaded(List.of(
                        RelayRig.radio(RelayRig.FAVOURITE, "Radio One", OTHER)));
                    script.relay.directory.listed(script.relay.rig.states.catalogue().favourites());
                }
                case "moved already" -> room.intent = new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, true, true);
                case "not what was played" -> room.intent = new RelayRoom.Intent(RelayRig.id(), OTHER, false, true);
                default -> room.transport = TransportState.TRANSITIONING;
            }

            script.learning.movePending();

            assertThat(room.pending).isNull();
        }
    }

    @Test
    void aMoveIsNotedForARoomThatCanTakeOne() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = direct(script);
            script.ramp = true;

            script.learning.movePending();

            assertThat(room.pending).isNotNull();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"paused", "stopped", "not ours", "another station", "left off", "reloaded too often",
        "moved on", "a command since"})
    void aMoveNotedIsDroppedWhenTheRoomHasSinceChanged(String why) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = direct(script);
            room.pending = why.equals("a command since") ? new RelayRoom.Pending(identity(script), () -> false)
                : noted(script);
            switch (why) {
                case "paused" -> room.transport = TransportState.PAUSED;
                case "stopped" -> room.transport = TransportState.STOPPED;
                case "not ours" -> room.intent = null;
                case "another station" -> room.pending = new RelayRoom.Pending(
                    script.relay.directory.identity("another", OTHER), () -> true);
                case "left off" -> {
                    room.movedOut();
                    room.movedOut();
                }
                case "reloaded too often" -> directReloads(room);
                case "moved on" -> room.media = OTHER;
                default -> { }
            }

            script.learning.movePending();

            assertThat(script.sent).isEmpty();
            assertThat(room.pending).isNull();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"transitioning", "busy", "just pressed"})
    void aMoveNotedWaitsWhileTheRoomIsNotReadyForIt(String why) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = direct(script);
            RelayRoom.Pending move = noted(script);
            room.pending = move;
            switch (why) {
                case "transitioning" -> room.transport = TransportState.TRANSITIONING;
                case "busy" -> room.claim();
                default -> script.relay.counts.pressed(Set.of(RelayScript.player(1)), null);
            }

            script.learning.movePending();

            assertThat(script.sent).isEmpty();
            assertThat(room.pending).isSameAs(move);
        }
    }

    private static void send(RelayScript script, ReloadSpec.Move move, ReloadSpec.Result result) {
        script.answer(result);
        script.reloads.send(RelayScript.player(1),
            new ReloadSpec.Target(RelayRig.id(), RelayRig.ALIAS, RelayRig.URI, null), move, () -> true,
            ignored -> { });
    }

    private static ReloadSpec.Move move(String kind) {
        Set<TransportState> any = Set.of(TransportState.values());
        return switch (kind) {
            case "out" -> ReloadSpec.Move.toRelay("x-rincon-mp3radio://192.0.2.1:8791/radio/a", any);
            case "back" -> ReloadSpec.Move.toStation(any, any);
            default -> new ReloadSpec.Move(null, any, any, true);
        };
    }

    private static RelayRoom given(RelayScript script) {
        RelayStation station = learned(script);
        RelayRoom room = script.room(1);
        room.give(RelayKey.of(RelayRig.id(), RelayRig.URI), station);
        return room;
    }

    @ParameterizedTest
    @EnumSource(names = {"SENT", "FELL_BACK", "OWED"})
    void aMoveOutThatMayHaveInterruptedCountsAndSaysNothingOfTheStationComeOff(ReloadSpec.Result result) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = given(script);

            send(script, move("out"), result);
            send(script, move("out"), result);

            assertThat(room.capped()).isTrue();
            assertThat(room.left).isNull();
        }
    }

    @ParameterizedTest
    @EnumSource(names = {"SENT", "FELL_BACK", "OWED"})
    void aWayBackCountsTowardsTheReloadsButNotAsAMoveAndNotesTheStationComeOff(ReloadSpec.Result result) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = given(script);

            send(script, move("back"), result);
            assertThat(room.left).isNotNull();
            send(script, move("back"), result);

            assertThat(room.capped()).isFalse();
            assertThat(room.mayMove()).isFalse();
        }
    }

    @ParameterizedTest
    @EnumSource(names = {"SENT", "FELL_BACK", "OWED"})
    void aResumeCountsForNothing(ReloadSpec.Result result) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = given(script);

            send(script, move("resume"), result);
            send(script, move("resume"), result);

            assertThat(room.capped()).isFalse();
            assertThat(room.mayMove()).isTrue();
            assertThat(room.left).isNull();
        }
    }

    @ParameterizedTest
    @EnumSource(names = {"SKIPPED", "FAILED", "MOVED_ON", "RAMP"})
    void aReloadThatInterruptedNothingCountsForNothing(ReloadSpec.Result result) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = given(script);

            send(script, move("out"), result);
            send(script, move("back"), result);
            send(script, move("out"), result);

            assertThat(room.capped()).isFalse();
            assertThat(room.mayMove()).isTrue();
            assertThat(room.left).isNull();
        }
    }

    @ParameterizedTest
    @EnumSource(names = {"SENT", "FELL_BACK", "OWED"})
    void theRoomStaysClaimedUntilAllOfAReloadIsNoted(ReloadSpec.Result result) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = given(script);
            RelayStation station = script.relay.directory.station(identity(script)).orElseThrow();
            room.movedOut();
            AtomicBoolean busyInside = new AtomicBoolean();
            script.answer(result);

            script.reloads.send(RelayScript.player(1),
                new ReloadSpec.Target(RelayRig.id(), RelayRig.ALIAS, RelayRig.URI, null), move("out"), () -> true,
                ignored -> {
                    busyInside.set(room.busy());
                    room.left = station;
                });

            assertThat(busyInside).isTrue();
            assertThat(room.busy()).isFalse();
            assertThat(room.capped()).isTrue();
            assertThat(room.left).isSameAs(station);
        }
    }

    @ParameterizedTest
    @EnumSource(names = {"SENT", "FELL_BACK", "OWED"})
    void aCallbackThatThrowsStillLetsTheRoomGo(ReloadSpec.Result result) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = given(script);
            script.answer(result);

            assertThatThrownBy(() -> script.reloads.send(RelayScript.player(1),
                new ReloadSpec.Target(RelayRig.id(), RelayRig.ALIAS, RelayRig.URI, null), move("out"), () -> true,
                ignored -> {
                    throw new IllegalStateException("told");
                })).hasMessage("told");

            assertThat(room.busy()).isFalse();
        }
    }

    private static RelayRoom quietOnAStaleStation(RelayScript script, TransportState state) {
        RelayStation station = learned(script);
        RelayRoom room = script.room(1);
        room.media = "x-rincon-mp3radio://192.0.2.1:8791/radio/"
            + RelayKey.of(RelayRig.id(), RelayRig.URI).favouriteId() + "-"
            + RelayKey.of(RelayRig.id(), RelayRig.URI).version();
        room.transport = state;
        script.relay.directory.stale(identity(script), station);
        return room;
    }

    @ParameterizedTest
    @EnumSource(names = {"PLAYING", "TRANSITIONING"})
    void aRoomThatIsHeardIsNotGivenItsAddressQuietly(TransportState state) {
        try (RelayScript script = new RelayScript(1)) {
            quietOnAStaleStation(script, state);

            script.fallbacks.watch(RelayScript.player(1));

            assertThat(script.sent).isEmpty();
        }
    }

    @Test
    void noQuietLoadIsDecidedWhileACheckIsOpen() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = quietOnAStaleStation(script, TransportState.STOPPED);
            room.check = new RelayRoom.Check(RelayKey.of(FavouriteIds.of("any"), "any"), null, 0, 0, null, () -> true,
                false, false);

            script.fallbacks.watch(RelayScript.player(1));

            assertThat(script.sent).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"a check", "a debt"})
    void theQuietLoadIsNoLongerWantedOnceSomethingIsOpenForTheRoom(String what) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = quietOnAStaleStation(script, TransportState.STOPPED);
            script.fallbacks.watch(RelayScript.player(1));
            assertThat(script.sent).hasSize(1);
            assertThat(script.sent.getFirst().unchanged().getAsBoolean()).isTrue();
            RelayKey key = RelayKey.of(FavouriteIds.of("any"), "any");

            if ("a check".equals(what)) {
                room.check = new RelayRoom.Check(key, null, 0, 0, null, () -> true, false, false);
            } else {
                room.owed = new RelayRoom.Owed(key, () -> true, 0,
                    new RelayRoom.Standing(null, Set.of(), Set.of(), null, false, false, null, 0));
            }

            assertThat(script.sent.getFirst().unchanged().getAsBoolean()).isFalse();
        }
    }

    @Test
    void theCountOfMovesStartsAgainWithAPlayEvenAfterOne() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = script.room(1);
            room.movedOut();

            room.played(null);

            assertThat(room.movedOut()).isFalse();
            assertThat(room.capped()).isFalse();
        }
    }
}
