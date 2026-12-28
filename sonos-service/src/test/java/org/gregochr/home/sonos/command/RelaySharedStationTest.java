package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.room.StationIds;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayUris;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Two favourites of one Global Player station share what the relay knows of it, and nothing else. */
class RelaySharedStationTest {

    private static final String FIRST = "FV:2/11";
    private static final String SECOND = "FV:2/12";
    private static final String FIRST_URI = "x-sonosapi-stream:global_svc_901?sid=279&flags=8292&sn=1";
    private static final String SECOND_URI = "x-sonosapi-stream:global_svc_901?sid=279&flags=8300&sn=1";
    private static final String ELSEWHERE = "x-sonosapi-stream:global_svc_902?sid=279&flags=8292&sn=1";

    private static Favourite first(String uri) {
        return RelayRig.radio(FIRST, "Calm", uri);
    }

    private static Favourite second() {
        return RelayRig.radio(SECOND, "Calm too", SECOND_URI);
    }

    static RelayRig rig(int... players) {
        RelayRig relay = new RelayRig(SonosRig.of(players), true, false);
        lists(relay, first(FIRST_URI), second());
        return relay;
    }

    static void lists(RelayRig relay, Favourite... favourites) {
        relay.rig.states.favouritesLoaded(List.of(favourites));
        relay.rig.sonos.favouritesAre(new CallResult.Ok<>(List.of(favourites)));
    }

    private static FavouriteSpec spec(String favourite) {
        return new FavouriteSpec("fav", FavouriteIds.of(favourite), null, null);
    }

    /** Plays a favourite on a room, which reports the address back with the account's part as a speaker does. */
    static void plays(RelayRig relay, int room, String favourite, String uri) throws Exception {
        relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(FavouritePlay.played(uri)));
        relay.rig.runQueued(room, spec(favourite));
        String loaded = relay.rig.sonos.mediaNow(room);
        if (loaded == null || !loaded.startsWith("x-rincon-mp3radio:")) {
            String reported = uri.replaceAll("flags=[0-9]+", "flags=40");
            relay.rig.sonos.loadedOf(room, reported, RelayRig.TRACK);
            relay.shows(room, TransportState.PLAYING, reported);
        } else {
            relay.reportsBack(room);
        }
    }

    /** What a room was given after the first {@code since} loads. */
    private static List<String> givenTo(RelayRig relay, int room, int since) {
        List<String> loads = relay.rig.sonos.loadedFavourites();
        return loads.subList(since, loads.size()).stream().filter(load -> load.startsWith(room + " ")).toList();
    }

    private static int given(RelayRig relay) {
        return relay.rig.sonos.loadedFavourites().size();
    }

    @Test
    void aStationLearnedFromOneFavouriteIsPlayedThroughTheRelayByTheOtherAtOnce() throws Exception {
        try (RelayRig relay = rig(1, 2)) {
            plays(relay, 1, FIRST, FIRST_URI);
            relay.tick();
            relay.reportsBack(1);
            relay.rig.sonos.clearCalls();

            plays(relay, 2, SECOND, SECOND_URI);

            assertThat(relay.rig.sonos.calls()).filteredOn(call -> call.startsWith("playFavourite("))
                .containsExactly("playFavourite(2,relay)");
            assertThat(relay.stations).hasSize(1);
            assertThat(relay.rig.sonos.mediaNow(2)).isNotEqualTo(relay.rig.sonos.mediaNow(1));
        }
    }

    @Test
    void twoRoomsOfTwoFavouritesLearnTheStationOnceAndEachIsMovedWithItsOwn() throws Exception {
        try (RelayRig relay = rig(1, 2)) {
            plays(relay, 1, FIRST, FIRST_URI);
            plays(relay, 2, SECOND, SECOND_URI);
            relay.rig.sonos.clearCalls();

            relay.tick();

            assertThat(relay.stations).hasSize(1);
            assertThat(givenTo(relay, 1, 0)).containsExactly("1 " + FIRST_URI + " <DIDL/> relay");
            assertThat(givenTo(relay, 2, 0)).containsExactly("2 " + SECOND_URI + " <DIDL/> relay");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"removed", "renamed"})
    void oneFavouriteGoingOrBeingRenamedLeavesTheOtherRoomAsItWas(String change) throws Exception {
        try (RelayRig relay = rig(1, 2)) {
            plays(relay, 1, FIRST, FIRST_URI);
            relay.tick();
            relay.reportsBack(1);
            plays(relay, 2, SECOND, SECOND_URI);
            relay.stations.getFirst().listening(true);
            String other = relay.rig.sonos.mediaNow(2);
            relay.rig.sonos.clearCalls();

            if (change.equals("removed")) {
                lists(relay, second());
            } else {
                lists(relay, RelayRig.radio(FIRST, "Renamed", FIRST_URI), second());
            }
            relay.tick();

            assertThat(relay.loads()).isEmpty();
            assertThat(relay.rig.sonos.mediaNow(2)).isEqualTo(other);
            assertThat(relay.directory.station(StationIds.of(FavouriteIds.of(SECOND), SECOND_URI)))
                .hasValue(relay.stations.getFirst());
        }
    }

    @Test
    void aFavouriteMovedToAnotherNumberLeavesItsOldRoomOnTheOldStationAndFallsBackToTheOldFavourite()
        throws Exception {
        try (RelayRig relay = rig(1, 2)) {
            plays(relay, 1, FIRST, FIRST_URI);
            relay.tick();
            relay.reportsBack(1);
            relay.stations.getFirst().listening(true);
            String old = relay.rig.sonos.mediaNow(1);
            lists(relay, first(ELSEWHERE), second());
            plays(relay, 2, FIRST, ELSEWHERE);
            relay.tick();
            relay.reportsBack(2);
            relay.stations.get(1).listening(true);
            var names = RelayUris.key(old).orElseThrow();
            assertThat(relay.directory.served(names)).containsSame(relay.stations.getFirst());
            assertThat(relay.directory.served(RelayUris
                .key(relay.rig.sonos.mediaNow(2)).orElseThrow())).containsSame(relay.stations.get(1));
            int before = given(relay);

            relay.stations.getFirst().silence = Duration.ofSeconds(10);
            relay.tick();

            assertThat(givenTo(relay, 1, before)).containsExactly("1 " + FIRST_URI + " <DIDL/>");
            assertThat(givenTo(relay, 2, before)).isEmpty();
        }
    }

    @Test
    void theNameARoomIsOnIsStillServedAfterItsFavouriteIsEditedMoreTimesThanVersionsAreKept() throws Exception {
        try (RelayRig relay = rig(1)) {
            plays(relay, 1, FIRST, FIRST_URI);
            relay.tick();
            relay.reportsBack(1);
            relay.stations.getFirst().listening(true);
            var name = RelayUris.key(relay.rig.sonos.mediaNow(1)).orElseThrow();

            for (int edit = 1; edit <= 8; edit++) {
                lists(relay, first("x-sonosapi-stream:global_svc_" + edit + "?sid=279"));
                relay.tick();
            }

            assertThat(relay.directory.served(name)).containsSame(relay.stations.getFirst());
        }
    }

    @Test
    void aSilentStationTakesBothRoomsBackEachToItsOwnFavourite() throws Exception {
        try (RelayRig relay = rig(1, 2)) {
            plays(relay, 1, FIRST, FIRST_URI);
            relay.tick();
            relay.reportsBack(1);
            plays(relay, 2, SECOND, SECOND_URI);
            int before = given(relay);

            relay.stations.getFirst().silence = Duration.ofSeconds(10);
            relay.tick();

            assertThat(givenTo(relay, 1, before)).containsExactly("1 " + FIRST_URI + " <DIDL/>");
            assertThat(givenTo(relay, 2, before)).containsExactly("2 " + SECOND_URI + " <DIDL/>");
        }
    }

    @Test
    void aNameOfferedToARoomAndNotYetSentOutlastsEveryLaterEdit() throws Exception {
        try (RelayRig relay = rig(1)) {
            String shared = "x-sonosapi-stream:global_svc_901?sid=279&flags=8292&sn=1";
            lists(relay, RelayRig.radio("FV:2/11", "Calm", shared));
            relay.directory.listed(relay.rig.states.catalogue().favourites());
            var identity = relay.directory.identity(FavouriteIds.of("FV:2/11"), shared);
            relay.directory.judged(identity, relay.directory.learn(FavouriteIds.of("FV:2/11"), shared,
                new StationAddress("https://stream.example.com/one")), Verdict.SUITABLE);
            var offer = relay.plays.offer(FavouriteIds.of("FV:2/11"), FakeIds.player(1)).orElseThrow();

            for (int edit = 10; edit < 20; edit++) {
                lists(relay, RelayRig.radio("FV:2/11", "Calm",
                    "x-sonosapi-stream:global_svc_" + edit + "?sid=279&flags=8292&sn=1"));
                relay.directory.listed(relay.rig.states.catalogue().favourites());
            }

            assertThat(relay.directory.served(RelayUris.key(offer.source().relayUri()).orElseThrow())).isPresent();
        }
    }
}
