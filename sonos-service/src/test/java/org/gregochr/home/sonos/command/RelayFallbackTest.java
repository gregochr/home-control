package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.sonos.testing.Current;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Never worse than today, at start-up and at shutdown (docs/STEP-11.md 3.5). */
class RelayFallbackTest {

    private static final String BACK = "load(1,own,play)";

    private static RelayRig onTheRelay() throws Exception {
        RelayRig relay = new RelayRig(SonosRig.of(1));
        // Who is on the station is for a test to say.
        relay.onNewStation = station -> station.hungUp = true;
        relay.moved(1);
        relay.rig.sonos.clearCalls();
        return relay;
    }

    @Test
    void silenceOfTenSecondsMovesTheRoomBackAndNotOneShortOfIt() throws Exception {
        try (RelayRig relay = onTheRelay()) {
            relay.stations.get(0).silence = Duration.ofMillis(9999);
            relay.tick();
            assertThat(relay.loads()).isEmpty();

            relay.stations.get(0).silence = Duration.ofSeconds(10);
            relay.tick();

            assertThat(relay.loads()).containsExactly(BACK);
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
        }
    }

    @Test
    void aStationWithNoAudioIsLeftAloneForFiveMinutesThenTen() throws Exception {
        try (RelayRig relay = onTheRelay()) {
            relay.stations.get(0).silence = Duration.ofSeconds(10);
            relay.tick();
            relay.reportsBack(1);

            assertThat(relay.directory.offer(RelayRig.id())).isEmpty();
            relay.advance(Duration.ofMinutes(5).plusSeconds(1));
            assertThat(relay.directory.offer(RelayRig.id())).isPresent();
            Current.noAudio(relay.directory, RelayRig.id());
            relay.advance(Duration.ofMinutes(10).minusSeconds(1));
            assertThat(relay.directory.offer(RelayRig.id())).isEmpty();
            relay.advance(Duration.ofSeconds(2));
            assertThat(relay.directory.offer(RelayRig.id())).isPresent();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"joins", "unsuitable"})
    void aStationThatFailsIsMovedOffAndNotUsedForADay(String why) throws Exception {
        try (RelayRig relay = onTheRelay()) {
            if ("joins".equals(why)) {
                relay.stations.get(0).failedJoins = 3;
            } else {
                relay.stations.get(0).verdict = Verdict.UNSUITABLE;
            }

            relay.tick();

            assertThat(relay.loads()).containsExactly(BACK);
            relay.advance(Duration.ofHours(23));
            assertThat(relay.directory.offer(RelayRig.id())).isEmpty();
        }
    }

    @Test
    void twoFailedJoinsAreNotYetTooMany() throws Exception {
        try (RelayRig relay = onTheRelay()) {
            relay.stations.get(0).failedJoins = 2;

            relay.tick();

            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aRelayAddressWithNoStationBehindItIsMovedOff() throws Exception {
        try (RelayRig relay = onTheRelay()) {
            Current.replaced(relay.directory, RelayRig.id());

            relay.tick();

            assertThat(relay.loads()).containsExactly(BACK);
        }
    }

    @Test
    void aSpeakerThatNeverConnectsIsGivenItsStationAfterFiveSecondsEvenIfItHasStopped() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.onNewStation = station -> station.connected = false;
            // Never heard: no report says that it plays.
            relay.playsDirectly(1);
            relay.tick();
            relay.rig.sonos.clearCalls();
            relay.shows(1, TransportState.STOPPED, relay.relayUri());

            relay.advance(Duration.ofSeconds(4));
            relay.tick();
            assertThat(relay.loads()).isEmpty();
            relay.advance(Duration.ofSeconds(2));
            relay.tick();

            assertThat(relay.loads()).containsExactly(BACK);
        }
    }

    @Test
    void threeMissesWithNoSpeakerEverConnectedSwitchTheRelayToUnreachableForAnHour() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2, 3))) {
            relay.onNewStation = station -> station.connected = false;
            relay.moved(1);
            for (int room = 2; room <= 3; room++) {
                relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(FavouritePlay.played(RelayRig.URI)));
                relay.rig.runQueued(room, relay.spec());
                relay.reportsBack(room);
            }
            relay.advance(Duration.ofSeconds(6));

            relay.tick();

            assertThat(relay.directory.status()).isEqualTo("unreachable");
            assertThat(relay.directory.offer(RelayRig.id())).isEmpty();
            relay.tick();
            assertThat(relay.reported(1)).isNotNull();
            relay.advance(Duration.ofHours(1).plusSeconds(1));
            assertThat(relay.directory.status()).isEqualTo("on");
        }
    }

    @Test
    void aSpeakerThatHasConnectedOnceNeverMakesTheRelayUnreachable() throws Exception {
        try (RelayRig relay = onTheRelay()) {
            relay.advance(Duration.ofSeconds(6));
            relay.tick();

            for (int i = 0; i < 5; i++) {
                assertThat(relay.directory.missed()).isFalse();
            }
            assertThat(relay.directory.status()).isEqualTo("on");
        }
    }

    @Test
    void aMoveToTheRelayIsRefusedUnlessAReloadBackWouldStillFitTheLimit() throws Exception {
        try (RelayRig relay = onTheRelay()) {
            // Reload one was the move. Two: back to the station. A move now would leave no room to come back.
            relay.stations.get(0).silence = Duration.ofSeconds(10);
            relay.tick();
            relay.reportsBack(1);
            relay.stations.get(0).silence = Duration.ZERO;
            relay.advance(Duration.ofMinutes(6));
            relay.rig.sonos.clearCalls();

            relay.rig.runQueued(1, relay.spec());

            assertThat(relay.rig.sonos.calls()).containsExactly("playFavourite(1)");
            relay.advance(Duration.ofMinutes(10));
            relay.rig.sonos.clearCalls();
            relay.rig.runQueued(1, relay.spec());
            assertThat(relay.rig.sonos.calls()).containsExactly("playFavourite(1,relay)", "play(1)");
        }
    }

    @Test
    void aReloadBackToTheStationIsSentEvenWhenTheLimitIsUsedUp() throws Exception {
        try (RelayRig relay = onTheRelay()) {
            var room = relay.plays.rooms().of(FakeIds.player(1));
            room.reloaded();
            room.reloaded();
            assertThat(room.direct()).isTrue();
            relay.stations.get(0).silence = Duration.ofSeconds(10);
            relay.rig.sonos.clearCalls();

            relay.tick();

            assertThat(relay.loads()).containsExactly(BACK);
        }
    }

    @Test
    void aStationThatDeliversNoAudioInTimePlaysDirectlyAndIsLearnedAgain() throws Exception {
        try (RelayRig relay = onTheRelay()) {
            relay.stations.get(0).audio = false;

            relay.playsDirectly(1);
            assertThat(relay.rig.sonos.calls()).contains("playFavourite(1)").doesNotContain("playFavourite(1,relay)");
            assertThat(relay.directory.offer(RelayRig.id())).isEmpty();
            relay.stations.get(0).audio = true;
            relay.advance(Duration.ofSeconds(31));
            relay.tick();

            // Learned again at the same address: the same station, offered once more.
            assertThat(relay.stations).hasSize(1);
            assertThat(relay.directory.offer(RelayRig.id())).isPresent();
        }
    }

    @Test
    void shutdownGivesAPlayingRoomItsFavouriteAndLeavesAStoppedOneStopped() throws Exception {
        for (boolean playing : new boolean[] {true, false}) {
            try (RelayRig relay = onTheRelay()) {
                if (!playing) {
                    relay.shows(1, TransportState.STOPPED, relay.relayUri());
                }

                relay.supervisor.giveBack(Duration.ofSeconds(6));
                relay.settle();

                assertThat(relay.loads()).containsExactly(playing ? BACK : "load(1,own,keep)");
            }
        }
    }

    @Test
    void afterShutdownHasBegunNothingMovesToTheRelay() throws Exception {
        try (RelayRig relay = onTheRelay()) {
            relay.supervisor.giveBack(Duration.ofSeconds(6));
            relay.settle();
            relay.rig.sonos.clearCalls();

            relay.rig.runQueued(1, relay.spec());
            relay.tick();

            assertThat(relay.rig.sonos.calls()).containsExactly("playFavourite(1)");
        }
    }

    @ParameterizedTest
    @CsvSource({
        "PLAYING, PLAYING, 'load(1,own,play)'",
        "PLAYING, STOPPED, 'load(1,own,play)'",
        "STOPPED, STOPPED, 'load(1,own,keep)'",
        "PAUSED, PAUSED, 'load(1,own,keep)'"
    })
    void aRoomLeftOnARelayAddressByAnEarlierRunGetsItsFavouriteAndAStoppedOneIsNotStarted(
        TransportState first, TransportState now, String load) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            leftOver(relay, first);
            relay.rig.sonos.transportOf(1, now);

            relay.tick();
            relay.reportsBack(1);
            relay.advance(Duration.ofSeconds(31));
            relay.tick();

            assertThat(relay.loads()).containsExactly(load);
        }
    }

    @Test
    void aLeftOverRoomWaitsForTheFavouritesAndIsTriedAgainIfTheReloadFails() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false, false)) {
            leftOver(relay, TransportState.PLAYING);
            relay.tick();
            assertThat(relay.reloads()).isEmpty();

            relay.rig.states.favouritesLoaded(RelayRig.favourites(RelayRig.URI));
            relay.rig.sonos.failNext(Step.SET_URI, 1, new CallResult.TimedOut<>(Step.SET_URI));
            relay.tick();
            relay.tick();
            assertThat(relay.reloads()).hasSize(1);
            relay.advance(Duration.ofSeconds(6));
            relay.tick();

            assertThat(relay.reloads()).hasSize(2);
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
        }
    }

    @Test
    void aRoomThatIsOnTheRelayAfterItsFirstReportIsNotTakenForALeftOverOne() throws Exception {
        try (RelayRig relay = onTheRelay()) {
            relay.tick();

            assertThat(relay.loads()).isEmpty();
        }
    }

    /** The speaker's first report names a relay address from an earlier run and an earlier host address. */
    private static void leftOver(RelayRig relay, TransportState state) {
        String old = "x-rincon-mp3radio://192.0.2.99:8791/radio/" + RelayRig.named();
        relay.listed();
        relay.rig.sonos.transportOf(1, state);
        relay.rig.sonos.loadedOf(1, old, null);
        relay.rig.sonos.report(1, new PlayerReport(state, old, SourceKind.RADIO, null, null, null,
            TrackState.ABSENT, null, null, null));
    }
}
