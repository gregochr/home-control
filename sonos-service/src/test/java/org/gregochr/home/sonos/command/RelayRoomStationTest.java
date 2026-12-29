package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;

import org.gregochr.home.sonos.room.StationIds;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.NonRoom;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.testing.FakeStation;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A room is judged by the station its own speakers are connected to (docs/STEP-11.md 3.5). Room 1 is a stereo pair:
 * its player at .1 and the bonded one at .9; room 2 is at .2.
 */
class RelayRoomStationTest {

    private static final String NEW_URI = "x-sonosapi-stream:s9?sid=254";
    private static final InetAddress ONE = address(1);
    private static final InetAddress TWO = address(2);
    private static final InetAddress PARTNER = address(9);
    private static final String BACK = "load(1,own,play)";

    private static InetAddress address(int number) {
        return InetAddress.ofLiteral("192.0.2." + number);
    }

    /** Both rooms on the relay, at addresses of their own. */
    private static RelayRig onTheRelay(int... rooms) throws Exception {
        RelayRig relay = new RelayRig(SonosRig.of(1, 2));
        Topology now = relay.rig.sonos.topology().orElseThrow();
        List<Player> players = now.players().stream().map(player -> new Player(player.id(), player.roomName(),
            new InetSocketAddress(address(FakeNumbers.of(player)), 1400), player.bootSeq())).toList();
        NonRoom partner = new NonRoom(FakeNumbers.partner(), NonRoom.Kind.INVISIBLE,
            new InetSocketAddress(PARTNER, 1400), players.get(0).id());
        relay.rig.sonos.publish(new Topology(players, now.groups(), List.of(partner), List.of(), now.readSeq() + 1));
        // What is asked here is who is on which station: a test says so, and otherwise nobody is.
        relay.onNewStation = station -> station.hungUp = true;
        for (int room : rooms) {
            relay.moved(room);
        }
        relay.rig.sonos.clearCalls();
        return relay;
    }

    /** A new station for the same favourite at the same address, the old one's listeners staying. */
    private static FakeStation another(RelayRig relay, String path) {
        relay.directory.stale(StationIds.of(RelayRig.id(), null), relay.directory.station(StationIds.of(RelayRig.id(),
            null)).orElseThrow());
        FakeStation made = (FakeStation) relay.directory.learn(RelayRig.id(), RelayRig.URI,
            new StationAddress("https://stream.example.com/" + path));
        relay.directory.judged(StationIds.of(RelayRig.id(), null), made, Verdict.SUITABLE);
        return made;
    }

    /** The favourite edited and its new station learned: version 1 is served no more. */
    private static FakeStation replaced(RelayRig relay) {
        FakeStation made = (FakeStation) relay.directory.learn(RelayRig.id(), NEW_URI,
            new StationAddress("https://stream.example.com/new"));
        relay.directory.judged(StationIds.of(RelayRig.id(), null), made, Verdict.SUITABLE);
        return made;
    }

    @Test
    void aRoomWhoseConnectionDroppedIsMovedBackThoughAnotherRoomKeepsTheReplacedStationHeard() throws Exception {
        try (RelayRig relay = onTheRelay(1, 2)) {
            relay.stations.get(0).listensFrom(TWO);
            replaced(relay);

            relay.tick();

            assertThat(relay.loads()).containsExactly(BACK);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"own", "partner", "unknown"})
    void aRoomStillHeardOnAReplacedStationStaysOnIt(String listener) throws Exception {
        try (RelayRig relay = onTheRelay(1)) {
            relay.stations.get(0).listensFrom(switch (listener) {
                case "own" -> ONE;
                case "partner" -> PARTNER;
                default -> address(77);
            });
            replaced(relay);
            int reloads = relay.reloads().size();

            relay.tick();

            assertThat(relay.loads()).isEmpty();
            assertThat(relay.reloads()).hasSize(reloads);
        }
    }

    @ParameterizedTest
    @CsvSource({"10, 0, false", "0, 3, false", "0, 0, true"})
    void aRoomResumedOnANewStationIsJudgedByThatOne(int silence, int joins, boolean refused) throws Exception {
        try (RelayRig relay = onTheRelay(1)) {
            FakeStation next = another(relay, "next");
            next.listensFrom(ONE);
            next.silence = Duration.ofSeconds(silence);
            next.failedJoins = joins;
            next.refused = refused;

            relay.tick();

            assertThat(relay.loads()).containsExactly(BACK);
        }
    }

    @Test
    void theStationARoomWasSeenOnIsStillJudgedWhenAnotherHasTakenItsPlace() throws Exception {
        try (RelayRig relay = onTheRelay(1)) {
            FakeStation second = another(relay, "second");
            second.listensFrom(ONE);
            relay.tick();
            another(relay, "third");
            second.silence = Duration.ofSeconds(10);

            relay.tick();

            assertThat(relay.loads()).containsExactly(BACK);
        }
    }

    @Test
    void aFailedFirstPlayOfTheEditedFavouriteDoesNotPullARoomOffItsStation() throws Exception {
        try (RelayRig relay = onTheRelay(1)) {
            relay.stations.get(0).listensFrom(ONE);
            FakeStation next = replaced(relay);
            relay.plays.noAudioInTime(RelayRig.id(), new RelayDirectory.Known(next, NEW_URI,
                "unused"));

            relay.tick();

            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void anOldStationWithNoAudioInTimeLeavesTheNewOne() throws Exception {
        try (RelayRig relay = onTheRelay(1)) {
            var old = new RelayDirectory.Known(relay.stations.get(0), RelayRig.URI, "unused");
            FakeStation next = replaced(relay);

            relay.plays.noAudioInTime(RelayRig.id(), old);

            assertThat(relay.directory.station(StationIds.of(RelayRig.id(), null))).contains(next);
        }
    }

    @Test
    void anEditedFavouriteIsReadWithoutWaitingOutTheOldVersionsRead() throws Exception {
        try (RelayRig relay = onTheRelay(1)) {
            var edited = List.of(RelayRig.radio(RelayRig.FAVOURITE, "Radio One", NEW_URI));
            relay.rig.states.favouritesLoaded(edited);
            relay.rig.sonos.favouritesAre(new CallResult.Ok<>(edited));
            relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(FavouritePlay.played(NEW_URI)));
            relay.rig.runQueued(2, relay.spec());
            relay.rig.sonos.loadedOf(2, NEW_URI, RelayRig.OTHER_TRACK);
            relay.shows(2, TransportState.PLAYING, NEW_URI);

            relay.tick();

            assertThat(relay.stations).hasSize(2);
        }
    }

    @Test
    void aPlayWhoseRelayLoadTookEffectButTimedOutStillKeepsTheCopy() throws Exception {
        try (RelayRig relay = onTheRelay(1)) {
            relay.rig.sonos.failAfterApplying(Step.SET_URI, 2, new CallResult.TimedOut<>(Step.SET_URI));
            relay.rig.sonos.failAlways(Step.PLAY, 2, new CallResult.TimedOut<>(Step.PLAY));
            relay.directory.hold(RelayKeys.listed(), null);

            relay.rig.runQueued(2, relay.spec());

            assertThat(relay.directory.copyHeld(RelayKeys.listed())).map(RelayDirectory.Held::alias)
                .contains(RelayRig.ALIAS);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"partner", "newer"})
    void aConnectionOfAnyOfTheRoomsSpeakersToAnyStationOfTheAddressIsNoMiss(String which) throws Exception {
        try (RelayRig relay = onTheRelay(1)) {
            FakeStation first = relay.stations.get(0);
            first.connected = false;
            if ("partner".equals(which)) {
                first.connectedFrom(PARTNER);
            } else {
                another(relay, "newer").connectedFrom(ONE);
            }

            relay.advance(RelayPlays.CONNECT_WITHIN.plusMillis(1));
            relay.tick();

            assertThat(relay.loads()).isEmpty();
        }
    }
}
