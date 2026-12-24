package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.RejoinRig.reasons;
import static org.gregochr.home.sonos.command.RejoinRig.FIRST;
import static org.gregochr.home.sonos.command.RejoinRig.SECOND;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.TestSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** How a restart after a speaker rejoined is made, and when it is tried again (STEP-11 11.3). */
class RejoinRestartTest {

    private static final String RELAY_LOAD = "load(2,relay,play)";
    private static final String OWN_LOAD = "load(2,own,play)";

    private static <T> CallResult.Failure<T> unreachable(Step step) {
        return new CallResult.Unreachable<>(Reason.NO_ROUTE, step);
    }

    @Test
    void aLouderRoomIsTurnedDownBeforeTheFirstSound() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rig().sonos.volumeOf(FIRST, 55);
            rig.rejoin();

            rig.run(5);

            assertThat(rig.writes()).containsExactly("setVolume(2,20)", RELAY_LOAD, "play(2)");
            // The volume, then the last read of the speaker, then the load with nothing between.
            List<String> calls = rig.rig().sonos.calls().stream().filter(call -> call.endsWith("(2)")
                || call.contains("(2,")).toList();
            assertThat(calls.indexOf("volume(2)")).isLessThan(calls.indexOf("setVolume(2,20)"));
            assertThat(calls.indexOf("setVolume(2,20)")).isLessThan(calls.lastIndexOf("playing(2)"));
            assertThat(calls.indexOf(RELAY_LOAD)).isEqualTo(calls.lastIndexOf("playing(2)") + 1);
        }
    }

    @Test
    void theRoomsCapIsTheMostItIsGiven() throws Exception {
        try (RejoinRig rig = new RejoinRig(TestSettings.volumes(3, 60, Map.of("office", 15)))) {
            rig.playsOnTheRelay();
            rig.rig().sonos.volumeOf(FIRST, 55);
            rig.rejoin();

            rig.run(5);

            assertThat(rig.writes()).containsExactly("setVolume(2,15)", RELAY_LOAD, "play(2)");
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {20, 8})
    void aRoomNoLouderIsNotWritten(int volume) throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rig().sonos.volumeOf(FIRST, volume);
            rig.rejoin();

            rig.run(5);

            assertThat(rig.writes()).containsExactly(RELAY_LOAD, "play(2)");
            assertThat(rig.rig().sonos.volumeNow(FIRST)).isEqualTo(volume);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Step.class, names = {"GET_VOLUME", "SET_VOLUME"})
    void nothingIsStartedIfTheVolumeCannotBeReadOrSet(Step step) throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rig().sonos.volumeOf(FIRST, 55);
            rig.rig().sonos.failAlways(step, FIRST, unreachable(step));
            rig.rejoin();

            rig.run(40);

            assertThat(rig.loads()).isEmpty();
            assertThat(rig.writes()).noneMatch(call -> call.startsWith("play("));
        }
    }

    @Test
    void aFailedReadOfTheVolumeIsTriedAgain() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rig().sonos.failNext(Step.GET_VOLUME, FIRST, unreachable(Step.GET_VOLUME));
            rig.rejoin();

            rig.run(3);
            assertThat(rig.writes()).isEmpty();
            rig.run(4);
            assertThat(rig.writes()).isEmpty();
            rig.run(1);

            assertThat(rig.loads()).containsExactly(RELAY_LOAD);
        }
    }

    @Test
    void aFirstCallThatNeverArrivesIsTriedAgainFiveSecondsLater() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rig().sonos.failNext(Step.SET_URI, FIRST, unreachable(Step.SET_URI));
            rig.rejoin();

            rig.run(7);
            assertThat(rig.loads()).containsExactly(RELAY_LOAD);
            assertThat(rig.rig().sonos.transportNow(FIRST)).isEqualTo(TransportState.STOPPED);
            // The restart owes the room nothing of the kind 3.5 has: only its own debt is left.
            assertThat(rig.relay.plays.rooms().of(RejoinRig.id(FIRST)).owed).isNull();

            rig.run(1);

            assertThat(rig.loads()).containsExactly(RELAY_LOAD, RELAY_LOAD);
            assertThat(rig.rig().sonos.transportNow(FIRST)).isEqualTo(TransportState.PLAYING);
        }
    }

    @Test
    void afterFiveTriesItGivesUp() throws Exception {
        try (RejoinRig rig = new RejoinRig(); LogCapture log = new LogCapture()) {
            rig.playsOnTheRelay();
            rig.rig().sonos.failAlways(Step.SET_URI, FIRST, unreachable(Step.SET_URI));
            rig.rejoin();

            rig.run(55);

            assertThat(rig.loads()).hasSize(5);
            assertThat(reasons(log)).containsExactly("gave-up");
            assertThat(log.messages()).contains(
                "A room stopped by a speaker rejoining could not be started again after 5 tries");
        }
    }

    @Test
    void noMoreTriesAreMadeAfterSixtySeconds() throws Exception {
        try (RejoinRig rig = new RejoinRig(); LogCapture log = new LogCapture()) {
            rig.playsOnTheRelay();
            rig.online(FIRST, false);
            rig.rejoin();
            rig.lookOnly(52);
            rig.online(FIRST, true);
            rig.rig().sonos.failAlways(Step.SET_URI, FIRST, unreachable(Step.SET_URI));

            rig.run(30);

            // At 53 s and 58 s after the stop, and no more.
            assertThat(rig.loads()).hasSize(2);
            assertThat(reasons(log)).containsExactly("too-late");
        }
    }

    @Test
    void anOfflineSpeakerIsWaitedFor() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.online(FIRST, false);
            rig.rejoin();
            rig.lookOnly(20);
            assertThat(rig.writes()).isEmpty();
            rig.online(FIRST, true);

            rig.run(1);

            assertThat(rig.loads()).containsExactly(RELAY_LOAD);
        }
    }

    @Test
    void aStationNoLongerServedGivesTheRoomItsOwnAddress() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rejoin();
            rig.relay.directory.forget(RelayRig.id(), rig.station());

            rig.run(5);

            assertThat(rig.loads()).containsExactly(OWN_LOAD);
            assertThat(rig.rig().sonos.mediaNow(FIRST)).isEqualTo(RelayRig.URI);
        }
    }

    @Test
    void aStationThatGivesNoAudioGivesTheRoomItsOwnAddress() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.station().audio = false;
            rig.rejoin();

            rig.run(5);

            assertThat(rig.loads()).containsExactly(OWN_LOAD);
            assertThat(rig.station().audioPatience()).isEqualTo(Duration.ofSeconds(2));
        }
    }

    @Test
    void aStationForAnotherVersionOfTheFavouriteIsNotUsed() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rejoin();
            var edited = rig.relay.directory.learn(RelayRig.id(), RelayRig.URI + "&edited=1",
                new org.gregochr.home.sonos.relay.StationAddress("https://stream.example.com/edited"));
            rig.relay.directory.judged(RelayRig.id(), edited, Verdict.SUITABLE);

            rig.run(5);

            assertThat(rig.loads()).containsExactly(OWN_LOAD);
        }
    }

    @Test
    void aFavouriteEditedInTheCatalogueIsNotSentToTheRelay() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rejoin();
            rig.rig().states.favouritesLoaded(RelayRig.favourites(RelayRig.URI + "&edited=1"));

            rig.run(5);

            assertThat(rig.loads()).containsExactly(OWN_LOAD);
        }
    }

    @Test
    void aRoomThatMayNotBeMovedIsGivenItsOwnAddress() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.relay.plays.rooms().of(RejoinRig.id(FIRST)).reloaded();
            rig.relay.plays.rooms().of(RejoinRig.id(FIRST)).reloaded();
            rig.rejoin();

            rig.run(5);

            assertThat(rig.loads()).containsExactly(OWN_LOAD);
        }
    }

    @Test
    void theRestartCountsTowardsTheThreeReloads() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.relay.plays.rooms().of(RejoinRig.id(FIRST)).reloaded();
            rig.rejoin();

            rig.run(5);

            assertThat(rig.loads()).containsExactly(RELAY_LOAD);
            assertThat(rig.relay.plays.rooms().of(RejoinRig.id(FIRST)).mayMove()).isFalse();
        }
    }

    @Test
    void aMoveToTheRelayIsFollowedByTheConnectionCheck() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.station().connected = false;
            rig.rejoin();

            rig.run(3);
            var check = rig.relay.plays.rooms().of(RejoinRig.id(FIRST)).check;

            assertThat(check).isNotNull();
            assertThat(check.unchanged().getAsBoolean()).isTrue();
            // A speaker that never connects is given its own address, and started: nobody commanded it.
            rig.run(6);
            assertThat(rig.loads()).containsExactly(RELAY_LOAD, OWN_LOAD);
        }
    }

    @Test
    void theRoomInheritsWhatWasPlayedToTheOtherSpeaker() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            var room = rig.relay.plays.rooms().of(RejoinRig.id(FIRST));
            room.owe(RelayKeys.listed(), () -> true);
            rig.rejoin();

            rig.run(3);

            assertThat(room.intent.favouriteId()).isEqualTo(RelayRig.id());
            assertThat(room.intent.relayed()).isTrue();
            assertThat(room.given.station()).isSameAs(rig.station());
            // A debt left from before the speaker went away is not paid.
            assertThat(room.owed).isNull();
        }
    }

    @Test
    void aFourthRestartInAnHourIsNotMade() throws Exception {
        try (RejoinRig rig = new RejoinRig(); LogCapture log = new LogCapture()) {
            rig.playsOnTheRelay();
            for (int time = 1; time <= 4; time++) {
                if (time > 1) {
                    again(rig);
                }
                rig.rejoin();
                rig.run(5);
                rig.advance(Duration.ofMinutes(6));
            }

            assertThat(rig.loads()).hasSize(3);
            assertThat(reasons(log)).containsExactly("too-often");
            assertThat(log.messages().stream().filter(line -> line.startsWith("A speaker of a room keeps leaving")))
                .containsExactly("A speaker of a room keeps leaving: it has been started again 3 times in an hour "
                    + "room=office");
        }
    }

    @Test
    void anHourLaterItIsStartedAgain() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            for (int time = 1; time <= 3; time++) {
                if (time > 1) {
                    again(rig);
                }
                rig.rejoin();
                rig.run(5);
                rig.advance(Duration.ofMinutes(6));
            }
            rig.advance(Duration.ofMinutes(45));
            again(rig);
            rig.rejoin();
            rig.run(5);

            assertThat(rig.loads()).hasSize(4);
        }
    }

    /** The first speaker goes away again and the second is played the favourite, as before. */
    private static void again(RejoinRig rig) throws Exception {
        rig.publish(rig.apart());
        rig.rig().sonos.loadedOf(FIRST, null, null);
        rig.rig().sonos.transportOf(FIRST, TransportState.STOPPED);
        rig.rendering(SECOND, 20, false);
        rig.play();
        rig.relay.reportsBack(SECOND);
        rig.state(SECOND, TransportState.PLAYING, rig.relay.relayUri());
        rig.run(2);
        rig.station().endings = List.of();
    }
}
