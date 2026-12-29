package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.RelayStationByNumberTest.FAVOURITE;
import static org.gregochr.home.sonos.command.RelayStationByNumberTest.FAVOURITE_URI;
import static org.gregochr.home.sonos.command.RelayStationByNumberTest.NAMED;
import static org.gregochr.home.sonos.command.RelayStationByNumberTest.NUMBER;
import static org.gregochr.home.sonos.command.RelayStationByNumberTest.REPORTED;
import static org.gregochr.home.sonos.command.RelayStationByNumberTest.favourite;
import static org.gregochr.home.sonos.command.RelayStationByNumberTest.playsByNumber;
import static org.gregochr.home.sonos.command.RelayStationByNumberTest.playsTitled;
import static org.gregochr.home.sonos.command.RelayStationByNumberTest.reportsDirect;
import static org.gregochr.home.sonos.command.RelayStationByNumberTest.rig;
import static org.gregochr.home.sonos.command.RelayStationByNumberTest.roomKey;
import static org.gregochr.home.sonos.command.RelayStationByNumberTest.titlesSince;

import java.time.Duration;
import java.util.Map;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/**
 * A station played by its number is kept one record for each player: what was loaded, by which title, and whether the
 * speaker has said it holds it (docs/STEP-12B.md section 3).
 */
class RelayStationLoadTest {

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

            // Long after the relay's address was reported, so no late report of the direct play.
            relay.advance(Duration.ofSeconds(10));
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

    private static void playsNumber(RelayRig relay, int room, String number, String title) throws Exception {
        relay.commands.item(roomKey(relay, room), Bodies.json("{\"item\":{\"provider\":\"global-player\","
            + "\"type\":\"station\",\"id\":\"" + number + "\"},\"title\":\"" + title + "\"}"), SonosRig.CLIENT);
        relay.settle();
    }

    private static void movesToTheRelay(RelayRig relay, int room) throws Exception {
        relay.advance(Duration.ofSeconds(10));
        relay.tick();
        relay.reportsBack(room);
    }

    private static void assertGivenBackAs(RelayRig relay, int room, String title) throws Exception {
        int before = relay.rig.sonos.loadedTitles().size();
        relay.supervisor.giveBack(Duration.ofSeconds(2));
        relay.settle();
        relay.reportsBack(room);
        assertThat(titlesSince(relay, before)).containsExactly(title);
    }

    @Test
    void aLateReportOfTheStationBeforeDoesNotEndTheLoadOfThisOne() throws Exception {
        String other = "x-sonosapi-stream:global_svc_902?sid=279&flags=40&sn=1";
        try (RelayRig relay = rig(RelayRig.radio("FV:2/12", "Two", other))) {
            playsNumber(relay, 1, NUMBER, "First");
            playsNumber(relay, 1, "global_svc_902", "Second");
            reportsOther(relay, 1, REPORTED);
            reportsOther(relay, 1, other);

            assertThat(relay.reported(1).favourite()).isNull();
            movesToTheRelay(relay, 1);

            assertThat(relay.rig.sonos.loadedTitles()).containsExactly("Second");
        }
    }

    @Test
    void theQueueReportedAgainAsTheStationIsLoadedOverItDoesNotEndTheLoad() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            reportsOther(relay, 1, "x-rincon-queue:queue#0");
            playsByNumber(relay, 1);
            reportsOther(relay, 1, "x-rincon-queue:queue#0");

            reportsDirect(relay, 1);

            assertThat(relay.reported(1).favourite()).isNull();
        }
    }

    @Test
    void aLateReportOfTheDirectPlayAfterTheMoveKeepsTheTitle() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsTitled(relay, 1, "Mine");
            reportsDirect(relay, 1);
            relay.advance(Duration.ofSeconds(10));
            relay.tick();

            // The speaker's late report of the direct play, then its report of the move's load.
            reportsOther(relay, 1, REPORTED);
            reportsOther(relay, 1, NAMED);

            assertGivenBackAs(relay, 1, "Mine");
        }
    }

    @Test
    void aFavouriteGoneFromTheBrowseLeavesTheStationPlayingWithItsTitle() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsTitled(relay, 1, "Mine");
            reportsDirect(relay, 1);
            relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(new FavouritePlay(FavouritePlay.Kind.GONE, null)));

            relay.rig.runQueued(1, new FavouriteSpec("calm", FavouriteIds.of(FAVOURITE), null, null));

            assertThat(relay.reported(1).favourite()).isNull();
            movesToTheRelay(relay, 1);
            assertGivenBackAs(relay, 1, "Mine");
        }
    }

    @Test
    void anAlbumRefusedAtTheQueueLeavesTheStationPlayingWithItsTitle() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsTitled(relay, 1, "Mine");
            reportsDirect(relay, 1);
            relay.rig.sonos.failNext(Step.PLAY, 1, new CallResult.Refused<>(Refusal.UNPLAYABLE, 714,
                Step.ADD_TO_QUEUE));

            relay.commands.item(roomKey(relay, 1), Bodies.json("{\"item\":{\"provider\":\"apple-music\","
                + "\"type\":\"album\",\"id\":\"1234567890\"}}"), SonosRig.CLIENT);
            relay.settle();

            assertThat(relay.reported(1).favourite()).isNull();
            movesToTheRelay(relay, 1);
            assertGivenBackAs(relay, 1, "Mine");
        }
    }

    /** A room playing station 901 by number through the relay, which the way back is about to leave. */
    private static void relayedByNumber(RelayRig relay) throws Exception {
        playsByNumber(relay, 1);
        reportsDirect(relay, 1);
        movesToTheRelay(relay, 1);
    }

    @Test
    void aWayBackReportedWhileItsPlayIsStillOutNamesNoFavourite() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            relayedByNumber(relay);
            Gate held = relay.rig.sonos.hold(Step.PLAY, 1);
            relay.supervisor.giveBack(Duration.ofMillis(20));
            held.awaitEntered();

            reportsDirect(relay, 1);

            assertThat(relay.reported(1).favourite()).isNull();
            held.release();
            relay.settle();
            assertThat(relay.reported(1).favourite()).isNull();
        }
    }

    @Test
    void aWayBackThatTimedOutAndArrivesLateNamesNoFavourite() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            relayedByNumber(relay);
            relay.rig.sonos.applyLater(Step.SET_URI, 1, new CallResult.TimedOut<>(Step.SET_URI));
            relay.supervisor.giveBack(Duration.ofSeconds(2));
            relay.settle();

            relay.rig.sonos.applyNow();
            reportsDirect(relay, 1);

            assertThat(relay.reported(1).favourite()).isNull();
        }
    }

    @Test
    void aWayBackWhosePlayFailedThoughItStartedNamesNoFavourite() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            relayedByNumber(relay);
            relay.rig.sonos.failAfterApplying(Step.PLAY, 1, new CallResult.TimedOut<>(Step.PLAY));
            relay.supervisor.giveBack(Duration.ofSeconds(2));
            relay.settle();

            reportsDirect(relay, 1);

            assertThat(relay.reported(1).favourite()).isNull();
        }
    }

    @Test
    void aMoveTheSpeakerRefusesLeavesTheLoadOfTheDirectPlayAsItWas() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsByNumber(relay, 1);
            reportsDirect(relay, 1);
            relay.rig.sonos.failNext(Step.SET_URI, 1,
                new CallResult.Refused<>(Refusal.UNPLAYABLE, 714, Step.SET_URI));
            relay.advance(Duration.ofSeconds(10));
            relay.tick();
            assertThat(relay.loads()).containsExactly("load(1,relay,play)");
            assertThat(relay.reported(1).favourite()).isNull();

            // Seen, as it was before the move: other media ends it, and the favourite is named again.
            reportsOther(relay, 1, "x-rincon-queue:queue#0");
            reportsOther(relay, 1, FAVOURITE_URI);

            assertThat(relay.reported(1).favourite()).isEqualTo("calm");
        }
    }

    @Test
    void aRoomFoundOnTheNameFromAnEarlierRunIsNotGivenAnotherRoomsTitle() throws Exception {
        try (RelayRig relay = rig()) {
            playsTitled(relay, 1, "Dinner");
            reportsDirect(relay, 1);
            movesToTheRelay(relay, 1);
            int before = relay.rig.sonos.loadedTitles().size();

            relay.shows(2, TransportState.PLAYING, NAMED);
            relay.tick();
            relay.tick();

            assertThat(titlesSince(relay, before)).containsExactly(NUMBER);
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
