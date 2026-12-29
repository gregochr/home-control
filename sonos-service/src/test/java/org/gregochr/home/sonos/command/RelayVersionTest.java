package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A room on the relay keeps the favourite it was given, though the favourite is edited and another room is moved with
 * the new one (docs/STEP-11.md 3.5). Room 1 takes the old version, room 2 the new.
 */
class RelayVersionTest {

    private static final String NEW_URI = "x-sonosapi-stream:s9?sid=254";
    private static final String OLD_LOAD = "1 " + RelayRig.URI + " <DIDL/>";
    private static final String NEW_LOAD = "2 " + NEW_URI + " <DIDL new/>";

    private static RelayRig oneOnTheRelay() throws Exception {
        RelayRig relay = new RelayRig(SonosRig.of(1, 2));
        relay.moved(1);
        // Its connection to the old station is open.
        relay.stations.get(0).listening(true);
        relay.rig.sonos.clearCalls();
        return relay;
    }

    private static void edit(RelayRig relay) {
        List<Favourite> edited = List.of(new Favourite(RelayRig.FAVOURITE, "Radio One", FavouriteType.INSTANT_PLAY,
            NEW_URI, "<DIDL new/>", "object.item.audioItem.audioBroadcast"));
        relay.rig.states.favouritesLoaded(edited);
        relay.rig.sonos.favouritesAre(new CallResult.Ok<>(edited));
    }

    /** Room 2 plays the edited favourite directly, ready for the tick that learns and moves it. */
    private static void playsTheNewOne(RelayRig relay) throws Exception {
        edit(relay);
        relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(FavouritePlay.played(NEW_URI)));
        relay.rig.runQueued(2, relay.spec());
        relay.rig.sonos.loadedOf(2, NEW_URI, RelayRig.OTHER_TRACK);
        relay.shows(2, TransportState.PLAYING, NEW_URI);
    }

    private static void bothOnTheRelay(RelayRig relay) throws Exception {
        playsTheNewOne(relay);
        relay.tick();
        relay.reportsBack(2);
        relay.stations.get(1).listening(true);
        assertThat(relay.rig.sonos.mediaNow(2)).startsWith("x-rincon-mp3radio:")
            .isNotEqualTo(relay.rig.sonos.mediaNow(1));
    }

    private static List<String> givenToRoom(RelayRig relay, int room) {
        return relay.rig.sonos.loadedFavourites().stream().filter(load -> load.startsWith(room + " ")).toList();
    }

    @Test
    void aRoomStillListeningToTheOldStationStaysOnItThroughTheTicks() throws Exception {
        try (RelayRig relay = oneOnTheRelay()) {
            bothOnTheRelay(relay);
            relay.rig.sonos.clearCalls();

            relay.tick();

            assertThat(relay.loads()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anotherRoomsMoveWithTheEditedFavouriteLeavesARoomAsItWas(boolean refused) throws Exception {
        try (RelayRig relay = oneOnTheRelay()) {
            playsTheNewOne(relay);
            // What the edit itself does to room 1 (its favourite is listed no more) is already done.
            relay.reportsBack(1);
            RoomState before = relay.reported(1);
            if (refused) {
                relay.rig.sonos.failNext(Step.SET_URI, 2, new CallResult.TimedOut<>(Step.SET_URI));
            }

            relay.tick();
            relay.reportsBack(1);
            relay.reportsBack(2);

            assertThat(relay.reported(1)).isEqualTo(before);
            assertThat(relay.loads()).containsExactly("load(2,relay,play)");
        }
    }

    @Test
    void eachRoomWhoseStationFallsSilentIsGivenTheVersionItHolds() throws Exception {
        try (RelayRig relay = oneOnTheRelay()) {
            bothOnTheRelay(relay);
            relay.stations.get(0).silence = Duration.ofSeconds(10);
            relay.stations.get(1).silence = Duration.ofSeconds(10);

            relay.tick();

            assertThat(givenToRoom(relay, 1)).last().isEqualTo(OLD_LOAD);
            assertThat(givenToRoom(relay, 2)).last().isEqualTo(NEW_LOAD);
        }
    }

    @Test
    void aRoomOwedItsMusicIsGivenTheVersionItHolds() throws Exception {
        try (RelayRig relay = oneOnTheRelay()) {
            bothOnTheRelay(relay);
            relay.rig.sonos.failAlways(Step.PLAY, 1, new CallResult.TimedOut<>(Step.PLAY));
            relay.stations.get(0).silence = Duration.ofSeconds(10);
            relay.tick();
            relay.reportsBack(1);
            relay.rig.sonos.healAll();
            relay.rig.sonos.clearCalls();
            int before = givenToRoom(relay, 1).size();

            relay.advance(Duration.ofSeconds(31));
            relay.tick();

            assertThat(givenToRoom(relay, 1)).hasSizeGreaterThan(before).last().isEqualTo(OLD_LOAD);
        }
    }

    @Test
    void aPausedRoomWhoseAddressIsServedNoMoreIsGivenTheVersionItHoldsAndStaysPaused() throws Exception {
        try (RelayRig relay = oneOnTheRelay()) {
            // The move's connection check has ended.
            relay.advance(Duration.ofSeconds(6));
            relay.tick();
            relay.shows(1, TransportState.PAUSED, relay.rig.sonos.mediaNow(1));

            bothOnTheRelay(relay);
            relay.tick();

            assertThat(givenToRoom(relay, 1)).last().isEqualTo(OLD_LOAD);
            assertThat(relay.loads()).contains("load(1,own,keep)");
        }
    }

    @Test
    void shutdownGivesEachRoomTheVersionItHolds() throws Exception {
        try (RelayRig relay = oneOnTheRelay()) {
            bothOnTheRelay(relay);

            relay.supervisor.giveBack(Duration.ZERO);
            relay.settle();

            assertThat(givenToRoom(relay, 1)).last().isEqualTo(OLD_LOAD);
            assertThat(givenToRoom(relay, 2)).last().isEqualTo(NEW_LOAD);
        }
    }

    @Test
    void aRoomWhoseOldAddressCannotBeReconnectedToGoesBackToTheOldStation() throws Exception {
        try (RelayRig relay = oneOnTheRelay()) {
            bothOnTheRelay(relay);
            relay.stations.get(0).listening(false);
            relay.stations.get(0).hungUp = true;

            relay.tick();

            assertThat(givenToRoom(relay, 1)).last().isEqualTo(OLD_LOAD);
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
            assertThat(relay.rig.sonos.mediaNow(2)).startsWith("x-rincon-mp3radio:");
        }
    }

    @Test
    void anAddressFromAnEarlierRunOfAnotherVersionIsRecoveredFromTheCatalogue() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            String old = "x-rincon-mp3radio://192.0.2.99:8791/radio/" + RelayRig.id() + "-0123456789abcdef";
            relay.listed();
            relay.shows(1, TransportState.PLAYING, old);
            relay.rig.sonos.clearCalls();

            relay.tick();

            assertThat(givenToRoom(relay, 1)).containsExactly(OLD_LOAD);
        }
    }
}
