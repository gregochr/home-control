package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.RelayUris;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What is learned of a station is every room's; what happens to a room is that room's alone (ADR-0037). Rooms here play
 * favourites of one Global Player station.
 */
class RelayEachRoomTest {

    private static final String FIRST = "FV:2/11";
    private static final String SECOND = "FV:2/12";
    private static final String THIRD = "FV:2/13";
    private static final String FIRST_URI = "x-sonosapi-stream:global_svc_901?sid=279&flags=8292&sn=1";
    private static final String SECOND_URI = "x-sonosapi-stream:global_svc_901?sid=279&flags=8300&sn=1";
    private static final String THIRD_URI = "x-sonosapi-stream:global_svc_901?sid=279&flags=8324&sn=1";
    private static final String ELSEWHERE = "x-sonosapi-stream:global_svc_902?sid=279&flags=8292&sn=1";
    private static final String RELAY = "x-rincon-mp3radio:";

    private static Favourite first(String uri) {
        return RelayRig.radio(FIRST, "Calm", uri);
    }

    private static Favourite second() {
        return RelayRig.radio(SECOND, "Calm too", SECOND_URI);
    }

    private static RelayRig rig(int... players) {
        RelayRig relay = new RelayRig(SonosRig.of(players), true, false);
        RelaySharedStationTest.lists(relay, first(FIRST_URI), second());
        return relay;
    }

    private static void plays(RelayRig relay, int room, String favourite, String uri) throws Exception {
        RelaySharedStationTest.plays(relay, room, favourite, uri);
    }

    /** Room 1 plays the first favourite, the station is learned, and the room is moved. */
    private static void learned(RelayRig relay) throws Exception {
        plays(relay, 1, FIRST, FIRST_URI);
        relay.tick();
        relay.reportsBack(1);
        relay.stations.getFirst().listening(true);
    }

    private static boolean relayed(RelayRig relay, int room) {
        return relay.rig.sonos.mediaNow(room) != null && relay.rig.sonos.mediaNow(room).startsWith(RELAY);
    }

    private static RelayKey nameOf(RelayRig relay, int room) {
        return RelayUris.key(relay.rig.sonos.mediaNow(room)).orElseThrow();
    }

    @Test
    void aPlayThatWasOnTheWireWhenTheVerdictLandedIsMovedAfterwards() throws Exception {
        try (RelayRig relay = rig(1, 2)) {
            plays(relay, 1, FIRST, FIRST_URI);
            relay.judgeAtOnce = false;
            relay.tick();
            relay.rig.sonos.onCall(call -> {
                if (call.equals("playFavourite(2)")) {
                    relay.releaseJudges();
                }
            });
            plays(relay, 2, SECOND, SECOND_URI);

            relay.tick();

            assertThat(relayed(relay, 2)).isTrue();
        }
    }

    @Test
    void aRoomPausedWhenTheVerdictLandedIsMovedWhenItPlaysAgain() throws Exception {
        try (RelayRig relay = rig(1, 2)) {
            plays(relay, 1, FIRST, FIRST_URI);
            plays(relay, 2, SECOND, SECOND_URI);
            relay.shows(2, TransportState.PAUSED, relay.rig.sonos.mediaNow(2));
            relay.tick();
            assertThat(relayed(relay, 2)).isFalse();

            relay.shows(2, TransportState.PLAYING, relay.rig.sonos.mediaNow(2));
            relay.tick();

            assertThat(relayed(relay, 2)).isTrue();
        }
    }

    @Test
    void aRoomPausedAndResumedByThisServiceIsMoved() throws Exception {
        try (RelayRig relay = rig(1, 2)) {
            plays(relay, 1, FIRST, FIRST_URI);
            relay.judgeAtOnce = false;
            relay.tick();
            plays(relay, 2, SECOND, SECOND_URI);
            String room = relay.rig.room(2).path().substring("rooms/".length());
            relay.commands.transport(room, TransportSpec.Action.PAUSE, "test");
            relay.settle();
            relay.shows(2, TransportState.PAUSED, SECOND_URI);
            relay.releaseJudges();
            relay.tick();
            assertThat(relayed(relay, 2)).isFalse();

            relay.commands.transport(room, TransportSpec.Action.PLAY, "test");
            relay.settle();
            relay.shows(2, TransportState.PLAYING, SECOND_URI);
            relay.advance(Duration.ofSeconds(10));
            relay.tick();

            assertThat(relayed(relay, 2)).isTrue();
        }
    }

    @Test
    void aRoomAnotherAppPutOnSomethingElseIsNotMoved() throws Exception {
        try (RelayRig relay = rig(1, 2)) {
            plays(relay, 1, FIRST, FIRST_URI);
            plays(relay, 2, SECOND, SECOND_URI);
            relay.rig.sonos.loadedOf(2, ELSEWHERE, RelayRig.TRACK);
            relay.shows(2, TransportState.PLAYING, ELSEWHERE);

            relay.tick();
            relay.tick();

            assertThat(relay.rig.sonos.mediaNow(2)).isEqualTo(ELSEWHERE);
        }
    }

    @Test
    void aFavouriteNewerThanTheListIsMovedOnceTheListHasIt() throws Exception {
        try (RelayRig relay = rig(1, 2)) {
            learned(relay);
            Favourite third = RelayRig.radio(THIRD, "Calm three", THIRD_URI);
            relay.rig.sonos.favouritesAre(new CallResult.Ok<>(java.util.List.of(first(FIRST_URI), second(), third)));
            plays(relay, 2, THIRD, THIRD_URI);
            relay.tick();
            assertThat(relayed(relay, 2)).isFalse();

            RelaySharedStationTest.lists(relay, first(FIRST_URI), second(), third);
            relay.tick();

            assertThat(relayed(relay, 2)).isTrue();
            assertThat(relay.stations).hasSize(1);
        }
    }

    @Test
    void aListThatChangesBetweenTheDecisionAndTheSendMovesTheRoomAtTheNextTick() throws Exception {
        try (RelayRig relay = rig(1, 2)) {
            plays(relay, 1, FIRST, FIRST_URI);
            relay.judgeAtOnce = false;
            relay.tick();
            plays(relay, 2, SECOND, SECOND_URI);
            relay.releaseJudges();
            relay.judgeAtOnce = false;
            // The move is decided, and waits on another thread while the favourite is edited.
            relay.tick();
            RelaySharedStationTest.lists(relay, first(FIRST_URI), RelayRig.radio(SECOND, "Calm too", THIRD_URI));
            relay.tick();
            relay.releaseJudges();
            relay.settle();

            relay.tick();

            assertThat(relayed(relay, 2)).isTrue();
        }
    }

    @Test
    void aRoomSentBackBecauseItsSpeakerNeverConnectedIsNotMovedToThatStationAgain() throws Exception {
        try (RelayRig relay = rig(1)) {
            plays(relay, 1, FIRST, FIRST_URI);
            relay.tick();
            relay.reportsBack(1);
            relay.stations.getFirst().connected = false;
            relay.advance(Duration.ofSeconds(5));
            relay.tick();
            relay.reportsBack(1);
            assertThat(relayed(relay, 1)).isFalse();
            int loads = relay.loads().size();

            relay.advance(Duration.ofMinutes(16));
            relay.tick();
            relay.tick();

            assertThat(relay.loads()).hasSize(loads);
        }
    }

    @Test
    void oneRoomsFailedPlayLeavesTheAddressAnotherRoomWasGiven() throws Exception {
        try (RelayRig relay = rig(1, 2)) {
            plays(relay, 1, FIRST, FIRST_URI);
            relay.tick();
            relay.reportsBack(1);
            // Room 2 is given the address and has not connected: nobody listens.
            plays(relay, 2, SECOND, SECOND_URI);
            RelayKey given = nameOf(relay, 2);
            relay.stations.getFirst().audio = false;

            plays(relay, 1, FIRST, FIRST_URI);

            assertThat(relay.directory.served(given)).containsSame(relay.stations.getFirst());
            assertThat(relayed(relay, 2)).isTrue();
            assertThat(relay.rig.sonos.transportNow(2)).isEqualTo(TransportState.PLAYING);
        }
    }

    @Test
    void aRoomOfferedTheStationAndStillWaitingKeepsItThroughAnotherRoomsFailedPlay() throws Exception {
        try (RelayRig relay = rig(1, 2)) {
            learned(relay);
            relay.stations.getFirst().listening(false);
            var known = relay.directory.offer(FavouriteIds.of(FIRST)).orElseThrow();
            relay.stations.getFirst().onAwaitAudio(() ->
                relay.plays.noAudioInTime(FakeIds.player(1), FavouriteIds.of(FIRST), known));

            plays(relay, 2, SECOND, SECOND_URI);

            assertThat(relay.directory.served(nameOf(relay, 2))).containsSame(relay.stations.getFirst());
        }
    }

    @Test
    void aFailedReadHoldsBackOnlyTheRoomThatMadeIt() throws Exception {
        try (RelayRig relay = rig(1, 2)) {
            plays(relay, 1, FIRST, FIRST_URI);
            plays(relay, 2, SECOND, SECOND_URI);
            relay.reportsTrack(1, "x-rincon-stream:nothing");

            relay.tick();

            assertThat(relay.stations).hasSize(1);
            assertThat(relayed(relay, 2)).isTrue();
        }
    }

    @Test
    void twoRoomsOfTwoFavouritesOfOneStationAreReadOneAtATime() throws Exception {
        try (RelayRig relay = rig(1, 2)) {
            plays(relay, 1, FIRST, FIRST_URI);
            plays(relay, 2, SECOND, SECOND_URI);
            relay.judgeAtOnce = false;

            relay.tick();
            relay.tick();

            assertThat(relay.judges).hasSize(1);
        }
    }

    @Test
    void aRoomsFailedReadStandsForTheStationWhicheverFavouriteOfItTheRoomPlaysNext() throws Exception {
        try (RelayRig relay = rig(1)) {
            plays(relay, 1, FIRST, FIRST_URI);
            relay.reportsTrack(1, "x-rincon-stream:nothing");
            relay.tick();
            plays(relay, 1, SECOND, SECOND_URI);

            relay.advance(Duration.ofMinutes(4));
            relay.tick();

            assertThat(relay.stations).isEmpty();
            relay.advance(Duration.ofMinutes(1));
            relay.tick();
            assertThat(relay.stations).hasSize(1);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aRoomOnAnEditedFavouritesOldNameStaysOnTheStationThatNameIsOf(boolean paused) throws Exception {
        try (RelayRig relay = rig(1, 2)) {
            learned(relay);
            String old = relay.rig.sonos.mediaNow(1);
            if (paused) {
                relay.shows(1, TransportState.PAUSED, old);
            } else {
                relay.stations.getFirst().listening(false);
            }
            RelaySharedStationTest.lists(relay, first(ELSEWHERE), second());
            plays(relay, 2, FIRST, ELSEWHERE);
            relay.tick();

            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(old);
            assertThat(relay.directory.served(RelayUris.key(old).orElseThrow()))
                .containsSame(relay.stations.getFirst());
        }
    }

    @Test
    void theNameARoomWasSentAndHasNotReportedIsStillServedAfterEightEdits() throws Exception {
        try (RelayRig relay = rig(1)) {
            learned(relay);
            RelayKey sent = nameOf(relay, 1);
            relay.rig.sonos.loadedOf(1, FIRST_URI, RelayRig.TRACK);
            relay.shows(1, TransportState.STOPPED, FIRST_URI);

            for (int edit = 1; edit <= 8; edit++) {
                RelaySharedStationTest.lists(relay, first("x-sonosapi-stream:global_svc_" + edit + "?sid=279"));
                relay.tick();
            }

            assertThat(relay.directory.served(sent)).containsSame(relay.stations.getFirst());
        }
    }

    @Test
    void shutdownGivesAGlobalPlayerRoomItsOwnFavouriteBack() throws Exception {
        try (RelayRig relay = rig(1)) {
            learned(relay);

            relay.supervisor.giveBack(Duration.ZERO);
            relay.settle();

            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(FIRST_URI);
        }
    }

    @Test
    void aGlobalPlayerAddressLeftByACrashIsGivenItsFavourite() throws Exception {
        try (RelayRig relay = rig(1)) {
            String left = "x-rincon-mp3radio://192.0.2.99:8791/radio/" + FavouriteIds.of(FIRST) + "-"
                + RelayKey.of(FavouriteIds.of(FIRST), FIRST_URI).version();
            relay.rig.sonos.loadedOf(1, left, RelayRig.TRACK);
            relay.shows(1, TransportState.PLAYING, left);

            relay.tick();

            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(FIRST_URI);
        }
    }

    @Test
    void aGlobalPlayerRoomOwedItsMusicIsStartedAgain() throws Exception {
        try (RelayRig relay = rig(1)) {
            learned(relay);
            relay.rig.sonos.failAlways(Step.PLAY, 1, new CallResult.TimedOut<>(Step.PLAY));
            relay.stations.getFirst().silence = Duration.ofSeconds(10);
            relay.tick();
            relay.reportsBack(1);
            relay.rig.sonos.healAll();

            relay.advance(Duration.ofSeconds(31));
            relay.tick();

            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(FIRST_URI);
            assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
        }
    }
}
