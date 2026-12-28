package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.ItemValue;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.testing.Current;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A station played by its number, with no favourite (docs/STEP-12B.md section 3): the relay takes it as it takes the
 * station's favourite, one station being one station however it was started.
 */
class RelayStationByNumberTest {

    private static final String NUMBER = "global_svc_901";
    private static final String FAVOURITE = "FV:2/11";
    private static final String FAVOURITE_URI = "x-sonosapi-stream:global_svc_901?sid=279&flags=8292&sn=1";
    private static final String SENT = "x-sonosapi-stream:global_svc_901?sid=279&flags=8292";
    /** What a speaker says it is loaded with after a play by number: its own flags and account part. */
    private static final String REPORTED = "x-sonosapi-stream:global_svc_901?sid=279&flags=40&sn=1";
    private static final String NAMED = "x-rincon-mp3radio://127.0.0.1:8791/radio/global_svc_901";

    private static RelayRig rig(Favourite... favourites) {
        RelayRig relay = new RelayRig(SonosRig.of(1, 2), true, false);
        relay.rig.states.favouritesLoaded(List.of(favourites));
        relay.rig.sonos.favouritesAre(new CallResult.Ok<>(List.of(favourites)));
        return relay;
    }

    private static Favourite favourite() {
        return RelayRig.radio(FAVOURITE, "Calm", FAVOURITE_URI);
    }

    /** The titles of what was loaded after the first {@code count} loads. */
    private static List<String> titlesSince(RelayRig relay, int count) {
        List<String> titles = relay.rig.sonos.loadedTitles();
        return titles.subList(count, titles.size());
    }

    private static String roomKey(RelayRig relay, int room) {
        return relay.rig.states.catalogue().roomOf(FakeIds.player(room)).orElseThrow().key().value();
    }

    private static void playsByNumber(RelayRig relay, int room) throws Exception {
        String key = relay.rig.states.catalogue().roomOf(FakeIds.player(room)).orElseThrow().key().value();
        relay.commands.item(key, Bodies.json("{\"item\":{\"provider\":\"global-player\",\"type\":\"station\","
            + "\"id\":\"" + NUMBER + "\"}}"), SonosRig.CLIENT);
        relay.settle();
    }

    /** The speaker reports the direct play, with the address it has made of it and a stream address with a token. */
    private static void reportsDirect(RelayRig relay, int room) {
        relay.rig.sonos.loadedOf(room, REPORTED, RelayRig.TRACK);
        relay.shows(room, TransportState.PLAYING, REPORTED);
    }

    private static List<String> calls(RelayRig relay, String prefix) {
        return relay.rig.sonos.calls().stream().filter(call -> call.startsWith(prefix)).toList();
    }

    private static void assertNamesTheStationAndNoFavourite(RoomState state) {
        assertThat(state.item()).isEqualTo(new ItemValue("global-player", "station", NUMBER));
        assertThat(state.favourite()).isNull();
    }

    @Test
    void aStationNobodyHasAFavouriteOfPlaysByItsNumberAloneAndIsLearnedAndMovedToTheRelay() throws Exception {
        try (RelayRig relay = rig()) {
            playsByNumber(relay, 1);
            assertThat(calls(relay, "playStation(")).containsExactly("playStation(1,direct)");
            assertThat(calls(relay, "favourites")).isEmpty();
            assertThat(relay.rig.sonos.stationPlays()).extracting(Favourite::uri).containsExactly(SENT);
            reportsDirect(relay, 1);
            assertNamesTheStationAndNoFavourite(relay.reported(1));

            // Nothing is moved within 10 s of a command for the group.
            relay.advance(Duration.ofSeconds(10));
            relay.tick();
            relay.reportsBack(1);

            assertThat(relay.loads()).containsExactly("load(1,relay,play)");
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(NAMED);
            assertNamesTheStationAndNoFavourite(relay.reported(1));
        }
    }

    @Test
    void aStationLearnedFromItsFavouriteIsPlayedByNumberThroughTheRelayAtOnce() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(FavouritePlay.played(FAVOURITE_URI)));
            relay.rig.runQueued(1, new FavouriteSpec("calm", FavouriteIds.of(FAVOURITE), null, null));
            reportsDirect(relay, 1);
            relay.tick();
            relay.reportsBack(1);
            relay.rig.sonos.clearCalls();

            playsByNumber(relay, 2);
            relay.reportsBack(2);

            assertThat(calls(relay, "playStation(")).containsExactly("playStation(2,relay)");
            assertThat(relay.stations).hasSize(1);
            assertThat(relay.rig.sonos.mediaNow(2)).isEqualTo(NAMED);
            assertThat(relay.rig.sonos.stationPlays()).extracting(Favourite::title).containsExactly("Calm");
            assertNamesTheStationAndNoFavourite(relay.reported(2));
        }
    }

    @Test
    void aStationLearnedByNumberIsPlayedByItsFavouriteThroughTheRelayUnderTheFavouritesOwnName() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsByNumber(relay, 1);
            reportsDirect(relay, 1);
            relay.tick();
            relay.reportsBack(1);
            relay.rig.sonos.clearCalls();
            relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(FavouritePlay.played(FAVOURITE_URI)));

            relay.rig.runQueued(2, new FavouriteSpec("calm", FavouriteIds.of(FAVOURITE), null, null));
            relay.reportsBack(2);

            assertThat(calls(relay, "playFavourite(")).containsExactly("playFavourite(2,relay)");
            assertThat(relay.stations).hasSize(1);
            assertThat(relay.rig.sonos.mediaNow(2)).contains("/radio/" + FavouriteIds.of(FAVOURITE) + "-");
            assertThat(relay.reported(2).favourite()).isNotNull();
        }
    }

    private static void playsTitled(RelayRig relay, int room, String title) throws Exception {
        String key = relay.rig.states.catalogue().roomOf(FakeIds.player(room)).orElseThrow().key().value();
        relay.commands.item(key, Bodies.json("{\"item\":{\"provider\":\"global-player\",\"type\":\"station\","
            + "\"id\":\"" + NUMBER + "\"},\"title\":\"" + title + "\"}"), SonosRig.CLIENT);
        relay.settle();
    }

    @Test
    void theSpeakerIsGivenTheCallersTitleElseAFavouritesNameElseTheNumber() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsTitled(relay, 1, "Mine");
            playsByNumber(relay, 2);

            assertThat(relay.rig.sonos.stationPlays()).extracting(Favourite::title).containsExactly("Mine", "Calm");
        }
        try (RelayRig relay = rig()) {
            playsByNumber(relay, 1);

            assertThat(relay.rig.sonos.stationPlays()).extracting(Favourite::title).containsExactly(NUMBER);
        }
    }

    @Test
    void theTitleOfTheLoadStaysThroughTheMoveToTheRelayAndTheWayBack() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsTitled(relay, 1, "Mine");
            reportsDirect(relay, 1);
            relay.advance(Duration.ofSeconds(10));
            relay.tick();
            relay.reportsBack(1);
            assertThat(relay.rig.sonos.loadedTitles()).containsExactly("Mine");

            relay.advance(Duration.ofSeconds(6));
            relay.tick();
            relay.shows(1, TransportState.STOPPED, NAMED);
            Current.unsuitable(relay.directory, NUMBER);
            relay.tick();

            assertThat(relay.loads()).containsExactly("load(1,relay,play)", "load(1,own,keep)");
            assertThat(relay.rig.sonos.loadedTitles()).containsExactly("Mine", "Mine");
        }
    }

    @Test
    void aMoveUsesTheTitleOfTheLastLoad() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsTitled(relay, 1, "Old");
            playsTitled(relay, 1, "New");
            reportsDirect(relay, 1);
            relay.advance(Duration.ofSeconds(10));
            relay.tick();
            relay.reportsBack(1);

            assertThat(relay.rig.sonos.loadedTitles()).containsExactly("New");
        }
    }

    @Test
    void aFavouriteOfAStationPlaysAsItDidBeforeStationsHadNumbers() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(FavouritePlay.played(FAVOURITE_URI)));
            relay.rig.runQueued(1, new FavouriteSpec("calm", FavouriteIds.of(FAVOURITE), null, null));
            relay.rig.sonos.loadedOf(1, FAVOURITE_URI, RelayRig.TRACK);
            relay.shows(1, TransportState.PLAYING, FAVOURITE_URI);

            assertThat(calls(relay, "playStation(")).isEmpty();
            assertThat(calls(relay, "playFavourite(")).containsExactly("playFavourite(1)");
            assertThat(relay.reported(1).favourite()).isEqualTo("calm");
            assertThat(relay.reported(1).item()).isEqualTo(new ItemValue("global-player", "station", NUMBER));
        }
    }

    @Test
    void aRoomFoundOnAStationsNameFromAnEarlierRunIsGivenItsStationBack() throws Exception {
        try (RelayRig relay = rig()) {
            relay.shows(1, TransportState.PLAYING, NAMED);

            relay.tick();
            relay.tick();

            assertThat(relay.loads()).containsExactly("load(1,own,play)");
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(SENT);
        }
    }

    /** The speaker plays an address this service did not give it: after a restart, or started in the Sonos app. */
    private static void playsUnasked(RelayRig relay, int room, String uri) {
        relay.rig.sonos.loadedOf(room, uri, RelayRig.TRACK);
        relay.shows(room, TransportState.PLAYING, uri);
    }

    @Test
    void aStationNoFavouriteListsThatNothingHereStartedIsLearnedSoItsNextPlayUsesTheRelay() throws Exception {
        try (RelayRig relay = rig()) {
            playsUnasked(relay, 1, REPORTED);
            assertNamesTheStationAndNoFavourite(relay.reported(1));

            relay.tick();

            assertThat(relay.stations).hasSize(1);
            // It is left as it is, as any station this service did not start is.
            assertThat(relay.loads()).isEmpty();
            assertNamesTheStationAndNoFavourite(relay.reported(1));
            playsByNumber(relay, 2);
            assertThat(calls(relay, "playStation(")).containsExactly("playStation(2,relay)");
        }
    }

    @Test
    void thePlayerThatTakesTheStationOverLearnsItWithoutHavingBeenAskedForIt() throws Exception {
        try (RelayRig relay = rig()) {
            relay.rig.sonos.publish(Topologies.grouped(2, 1, 2));
            playsByNumber(relay, 1);
            relay.rig.sonos.publish(Topologies.groups(60, new int[] {2}, new int[] {1}));
            playsUnasked(relay, 2, REPORTED);

            relay.tick();

            assertThat(relay.stations).hasSize(1);
            assertThat(relay.loads()).isEmpty();
            relay.rig.sonos.clearCalls();
            playsByNumber(relay, 2);
            assertThat(calls(relay, "playStation(")).containsExactly("playStation(2,relay)");
        }
    }

    @Test
    void aFavouriteOfTheStationIsStillWhatItIsLearnedBy() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsUnasked(relay, 1, REPORTED);

            relay.tick();

            assertThat(relay.stations).hasSize(1);
            assertThat(relay.directory.offer(FavouriteIds.of(FAVOURITE))).get()
                .extracting(RelayDirectory.Known::favouriteUri).isEqualTo(FAVOURITE_URI);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"x-sonosapi-stream:global_svc_901?sid=254&flags=40&sn=1",
        "x-sonosapi-stream:global_svc_abc?sid=279&flags=40", "x-sonosapi-stream:global_svc_1234567?sid=279",
        "x-sonosapi-stream:s901?sid=279"})
    void anotherServicesOrAMalformedNumberIsNotTakenForAStation(String uri) throws Exception {
        try (RelayRig relay = rig()) {
            playsUnasked(relay, 1, uri);

            relay.tick();

            assertThat(relay.stations).isEmpty();
        }
    }

    @Test
    void aPauseWhileTheStationIsBeingLearnedLeavesTheRoomQuiet() throws Exception {
        try (RelayRig relay = rig()) {
            playsUnasked(relay, 1, REPORTED);
            String key = relay.rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();
            relay.duringVerdict(() -> relay.commands.transport(key, TransportSpec.Action.PAUSE, SonosRig.CLIENT));

            relay.tick();
            relay.advance(Duration.ofSeconds(30));
            relay.tick();

            assertThat(relay.stations).hasSize(1);
            assertThat(relay.loads()).isEmpty();
            assertThat(calls(relay, "pause(")).containsExactly("pause(1)");
            assertThat(calls(relay, "play(")).isEmpty();
        }
    }

    private static void reportsOther(RelayRig relay, int room, String uri) {
        relay.rig.sonos.loadedOf(room, uri, RelayRig.TRACK);
        relay.shows(room, TransportState.PLAYING, uri);
    }

    private static void assertNamesTheFavourite(RoomState state) {
        assertThat(state.favourite()).isEqualTo("calm");
    }

    @Test
    void theFavouriteStartedInTheAppAfterSomethingElseIsNamedAgain() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsByNumber(relay, 1);
            reportsDirect(relay, 1);
            assertThat(relay.reported(1).favourite()).isNull();
            relay.commands.item(roomKey(relay, 1), Bodies.json("{\"item\":{\"provider\":\"apple-music\","
                + "\"type\":\"album\",\"id\":\"1234567890\"}}"), SonosRig.CLIENT);
            relay.settle();
            reportsOther(relay, 1, "x-rincon-queue:queue#0");

            reportsOther(relay, 1, FAVOURITE_URI);

            assertNamesTheFavourite(relay.reported(1));
        }
    }

    @Test
    void theStationsOwnAddressInTheRelaysPlaceWithoutALoadOfOursIsTheFavourites() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsByNumber(relay, 1);
            reportsDirect(relay, 1);
            relay.advance(Duration.ofSeconds(10));
            relay.tick();
            relay.reportsBack(1);
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(NAMED);
            relay.rig.sonos.clearCalls();

            reportsOther(relay, 1, FAVOURITE_URI);

            assertNamesTheFavourite(relay.reported(1));
        }
    }

    @Test
    void ourOwnWayBackToTheStationsAddressStillNamesNoFavourite() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsByNumber(relay, 1);
            reportsDirect(relay, 1);
            relay.advance(Duration.ofSeconds(10));
            relay.tick();
            relay.reportsBack(1);

            relay.supervisor.giveBack(Duration.ofSeconds(2));
            relay.settle();
            relay.reportsBack(1);

            assertThat(relay.rig.sonos.mediaNow(1)).startsWith("x-sonosapi-stream:global_svc_901");
            assertThat(relay.reported(1).favourite()).isNull();
        }
    }

    @Test
    void aStationPlayedDirectlyByNumberIsTheFavouritesAfterAChangeOfLeader() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            relay.rig.sonos.publish(Topologies.grouped(2, 1, 2));
            playsByNumber(relay, 1);
            reportsDirect(relay, 1);
            assertThat(relay.reported(1).favourite()).isNull();

            relay.rig.sonos.publish(Topologies.groups(60, new int[] {2}, new int[] {1}));
            reportsOther(relay, 2, REPORTED);

            assertNamesTheFavourite(relay.reported(2));
        }
    }

    @Test
    void theRoomThatTakesTheMusicOverCallsItWhatItsLeaderDid() throws Exception {
        try (RelayRig relay = rig()) {
            relay.rig.sonos.publish(Topologies.groups(2, new int[] {1}, new int[] {2}));
            playsTitled(relay, 1, "Morning");
            playsTitled(relay, 2, "Dinner");
            relay.rig.sonos.publish(Topologies.groups(60, new int[] {2, 1}));
            relay.rig.sonos.publish(Topologies.groups(61, new int[] {1}, new int[] {2}));
            reportsDirect(relay, 1);
            relay.advance(Duration.ofSeconds(10));
            relay.tick();
            relay.reportsBack(1);
            int before = relay.rig.sonos.loadedTitles().size();

            relay.supervisor.giveBack(Duration.ofSeconds(2));
            relay.settle();

            assertThat(titlesSince(relay, before)).containsExactly("Dinner");
        }
    }

    @Test
    void aPlayStillBeingSentAtShutdownGivesTheHandBackItsTitle() throws Exception {
        try (RelayRig relay = rig()) {
            playsTitled(relay, 1, "A");
            reportsDirect(relay, 1);
            relay.advance(Duration.ofSeconds(10));
            relay.tick();
            relay.reportsBack(1);
            Gate held = relay.rig.sonos.hold(Step.PLAY, 1);
            relay.commands.item(roomKey(relay, 1), Bodies.json("{\"item\":{\"provider\":\"global-player\","
                + "\"type\":\"station\",\"id\":\"global_svc_901\"},\"title\":\"B\"}"), SonosRig.CLIENT);
            held.awaitEntered();
            int before = relay.rig.sonos.loadedTitles().size();

            relay.supervisor.giveBack(Duration.ofMillis(20));
            held.release();
            relay.settle();

            assertThat(titlesSince(relay, before)).isNotEmpty().containsOnly("B");
        }
    }

    @Test
    void noStreamAddressOrTokenReachesStateOrATextOfTheStation() throws Exception {
        try (RelayRig relay = rig()) {
            playsByNumber(relay, 1);
            reportsDirect(relay, 1);
            relay.tick();
            relay.reportsBack(1);

            assertThat(relay.rig.store.snapshot().values()).extracting(Object::toString)
                .allSatisfy(text -> assertThat(text).doesNotContain("SECRET", "stream.example.com"));
            assertThat(relay.rig.sonos.stationPlays()).extracting(Object::toString)
                .allSatisfy(text -> assertThat(text).doesNotContain("sid=279", NUMBER));
            assertThat(relay.reloads()).extracting(Object::toString)
                .allSatisfy(text -> assertThat(text).doesNotContain("SECRET", "stream.example.com"));
            assertThat(Map.of("reported", relay.reported(1)).toString()).doesNotContain("SECRET", "example.com");
        }
    }
}
