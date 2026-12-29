package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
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
import java.util.List;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.ItemValue;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/** What is played, said and shown around a play of a station by its number (docs/STEP-12B.md section 3). */
class RelayStationSaidTest {

    private static final String QUEUE = "x-rincon-queue:queue#0";
    private static final String OTHER_STATION = "x-sonosapi-stream:global_svc_902?sid=279&flags=40&sn=1";

    private static void reports(RelayRig relay, int room, String uri) {
        relay.rig.sonos.loadedOf(room, uri, RelayRig.TRACK);
        relay.shows(room, TransportState.PLAYING, uri);
    }

    private static List<String> calls(RelayRig relay) {
        return relay.rig.sonos.calls();
    }

    /** Something else, then the station's own address from the Sonos app. */
    private static void assertTheFavouriteIsNamedOnceOtherMediaCameBetween(RelayRig relay, int room) {
        reports(relay, room, QUEUE);
        reports(relay, room, FAVOURITE_URI);
        assertThat(relay.reported(room).favourite()).isEqualTo("calm");
    }

    /** Room 1 plays the station by its number and is moved to the relay, which teaches the service the station. */
    private static void learned(RelayRig relay) throws Exception {
        playsByNumber(relay, 1);
        reportsDirect(relay, 1);
        relay.advance(Duration.ofSeconds(10));
        relay.tick();
        relay.reportsBack(1);
    }

    private static void sendsStation(RelayRig relay, int room, String number, String more) {
        relay.commands.item(roomKey(relay, room), Bodies.json("{\"item\":{\"provider\":\"global-player\","
            + "\"type\":\"station\",\"id\":\"" + number + "\"}" + more + "}"), SonosRig.CLIENT);
    }

    private static void sendsAlbum(RelayRig relay, int room) {
        relay.commands.item(roomKey(relay, room), Bodies.json("{\"item\":{\"provider\":\"apple-music\","
            + "\"type\":\"album\",\"id\":\"1234567890\"}}"), SonosRig.CLIENT);
    }

    private static Outcome lastPlay(RelayRig relay) {
        return relay.rig.queues.outcomes().recent(null, SonosRig.CLIENT, 1).getFirst().status().outcome();
    }

    private static CallResult.Refused<Void> refused(Step step) {
        return new CallResult.Refused<>(Refusal.UNPLAYABLE, 714, step);
    }

    @Test
    void aPlayByNumberSucceedsAndOnceReportedIsEndedByOtherMedia() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsByNumber(relay, 1);
            assertThat(lastPlay(relay)).isInstanceOf(Outcome.Succeeded.class);
            reportsDirect(relay, 1);

            assertTheFavouriteIsNamedOnceOtherMediaCameBetween(relay, 1);
        }
    }

    @Test
    void aPlayThatMissedTheRelayIsEndedByOtherMediaOnceItsOwnAddressIsReported() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            learned(relay);
            relay.rig.sonos.failNext(Step.SET_URI, 2, refused(Step.SET_URI));

            playsByNumber(relay, 2);

            assertThat(lastPlay(relay)).isInstanceOf(Outcome.Succeeded.class);
            reportsDirect(relay, 2);
            assertTheFavouriteIsNamedOnceOtherMediaCameBetween(relay, 2);
        }
    }

    @Test
    void aMoveThatFellBackIsEndedByOtherMediaOnceTheStationsAddressIsReported() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsByNumber(relay, 1);
            reportsDirect(relay, 1);
            relay.rig.sonos.failNext(Step.PLAY, 1, refused(Step.PLAY));
            relay.rig.sonos.failNext(Step.PLAY, 1, refused(Step.PLAY));
            relay.advance(Duration.ofSeconds(10));
            relay.tick();
            assertThat(relay.loads()).containsExactly("load(1,relay,play)", "load(1,own,play)");

            reportsDirect(relay, 1);

            assertThat(relay.reported(1).favourite()).isNull();
            assertTheFavouriteIsNamedOnceOtherMediaCameBetween(relay, 1);
        }
    }

    @Test
    void aPlayTheClosingRelayNoLongerTakesIsSentDirectAndSaidAsOne() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            learned(relay);
            Gate held = relay.rig.sonos.hold(Step.SET_VOLUME, 2);
            sendsStation(relay, 2, NUMBER, ",\"volume\":20");
            held.awaitEntered();

            relay.supervisor.giveBack(Duration.ofMillis(20));
            held.release();
            relay.settle();

            assertThat(calls(relay)).contains("playStation(2,direct)").doesNotContain("playStation(2,relay)");
            assertThat(lastPlay(relay)).isInstanceOf(Outcome.Succeeded.class);
            reportsDirect(relay, 2);
            assertThat(relay.reported(2).favourite()).isNull();
            assertTheFavouriteIsNamedOnceOtherMediaCameBetween(relay, 2);
        }
    }

    @Test
    void aRefusedPlayThroughTheRelayLeavesTheMusicItsTitle() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsTitled(relay, 1, "Old");
            reportsDirect(relay, 1);
            relay.advance(Duration.ofSeconds(10));
            relay.tick();
            relay.reportsBack(1);
            relay.rig.sonos.failNext(Step.SET_URI, 1, refused(Step.SET_URI));
            relay.rig.sonos.failNext(Step.SET_URI, 1, refused(Step.SET_URI));

            playsTitled(relay, 1, "New");

            int before = relay.rig.sonos.loadedTitles().size();
            relay.supervisor.giveBack(Duration.ofSeconds(2));
            relay.settle();
            assertThat(titlesSince(relay, before)).containsExactly("Old");
        }
    }

    @Test
    void aMissedPlayWhoseRelayAddressWasReportedSaysTheDirectOneUnderTheCallersTitle() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            learned(relay);
            // The speaker takes the relay's address, and the Play after it fails.
            relay.rig.sonos.failNext(Step.PLAY, 2, refused(Step.PLAY));
            Gate held = relay.rig.sonos.hold(Step.PLAY, 2);
            sendsStation(relay, 2, NUMBER, ",\"title\":\"Mine\"");
            held.awaitEntered();
            reports(relay, 2, NAMED);
            held.release();
            relay.settle();
            reportsDirect(relay, 2);

            assertThat(relay.reported(2).favourite()).isNull();
            // The room is left direct after a miss, so the title of its next load is read where a move reads it.
            assertThat(relay.rig.states.loads().titled(FakeIds.player(2), GlobalPlayer.station(NUMBER, "", null))
                .title()).isEqualTo("Mine");
        }
    }

    @Test
    void aRelayAddressSetAndNotPlayedIsStillSaidWhenTheDirectOneIsRefused() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            learned(relay);
            relay.rig.sonos.failNext(Step.PLAY, 2, refused(Step.PLAY));
            Gate held = relay.rig.sonos.hold(Step.PLAY, 2);
            sendsStation(relay, 2, NUMBER, ",\"title\":\"Mine\"");
            held.awaitEntered();
            relay.rig.sonos.failNext(Step.SET_URI, 2, refused(Step.SET_URI));
            held.release();
            relay.settle();

            reports(relay, 2, NAMED);

            assertThat(relay.reported(2).favourite()).isNull();
            // Nothing moves a room after a miss, so the title of its next load is read where a move reads it.
            assertThat(relay.rig.states.loads().titled(FakeIds.player(2), GlobalPlayer.station(NUMBER, "", null))
                .title()).isEqualTo("Mine");
        }
    }

    @Test
    void anAlbumStillBeingAddedLeavesTheStationSaidWhateverElseIsReported() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsByNumber(relay, 1);
            reportsDirect(relay, 1);
            Gate held = relay.rig.sonos.hold(Step.PLAY, 1);
            sendsAlbum(relay, 1);
            held.awaitEntered();

            relay.rig.sonos.report(1, new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, 30,
                null, null));

            assertThat(relay.reported(1).favourite()).isNull();
            held.release();
            relay.settle();
        }
    }

    @Test
    void anotherStationNotYetReportedLeavesThePlayingOneSaidByNumber() throws Exception {
        try (RelayRig relay = rig(favourite(), RelayRig.radio("FV:2/12", "Two", OTHER_STATION))) {
            playsByNumber(relay, 1);
            reportsDirect(relay, 1);
            Gate held = relay.rig.sonos.hold(Step.PLAY, 1);
            sendsStation(relay, 1, "global_svc_902", "");
            held.awaitEntered();

            relay.shows(1, TransportState.PLAYING, REPORTED);

            assertThat(relay.reported(1).favourite()).isNull();
            held.release();
            relay.settle();
        }
    }

    @Test
    void aPlayByNumberThatTimesOutKeepsTheTitleOfTheStreamThatPlaysOn() throws Exception {
        try (RelayRig relay = rig()) {
            relay.commands.stream(roomKey(relay, 1), Bodies.json(
                "{\"url\":\"http://stream.example.com/news.mp3\",\"title\":\"News\"}"), SonosRig.CLIENT);
            relay.settle();
            reports(relay, 1, relay.rig.sonos.streams().getFirst().uri());
            assertThat(relay.reported(1).streamTitle()).isEqualTo("News");
            relay.rig.sonos.failNext(Step.SET_URI, 1, new CallResult.TimedOut<>(Step.SET_URI));

            playsByNumber(relay, 1);

            assertThat(relay.reported(1).streamTitle()).isEqualTo("News");
        }
    }

    @Test
    void aPlayOfWhatTheRoomAlreadyReportsIsSaidAtOnceWithNoFurtherReport() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            reports(relay, 1, FAVOURITE_URI);
            assertThat(relay.reported(1).favourite()).isEqualTo("calm");

            playsByNumber(relay, 1);

            assertThat(relay.reported(1).favourite()).isNull();
            assertTheFavouriteIsNamedOnceOtherMediaCameBetween(relay, 1);
        }
    }

    @Test
    void aReportWhileARefusedPlayWasOutDoesNotLeaveTheFavouriteNamed() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsByNumber(relay, 1);
            reportsDirect(relay, 1);
            Gate held = relay.rig.sonos.hold(Step.PLAY, 1);
            relay.rig.sonos.failNext(Step.PLAY, 1, refused(Step.ADD_TO_QUEUE));
            sendsAlbum(relay, 1);
            held.awaitEntered();
            reportsDirect(relay, 1);

            held.release();
            relay.settle();

            assertThat(relay.reported(1).favourite()).isNull();
        }
    }

    @Test
    void aRoomFoundOnAStationsNameIsSaidToPlayTheStationAndNoFavourite() {
        try (RelayRig relay = rig(favourite())) {
            reports(relay, 1, NAMED);

            assertThat(relay.reported(1).item()).isEqualTo(new ItemValue("global-player", "station", NUMBER));
            assertThat(relay.reported(1).favourite()).isNull();
        }
    }

    @Test
    void theNameOfAFavouriteOfThatStationIsBorrowedAndNoOthers() throws Exception {
        try (RelayRig relay = rig(RelayRig.radio("FV:2/3", "Web", RelayRig.OTHER_URI),
            RelayRig.radio("FV:2/12", "Two", OTHER_STATION), favourite())) {
            playsByNumber(relay, 1);

            assertThat(relay.rig.sonos.stationPlays()).extracting(Favourite::title).containsExactly("Calm");
        }
    }

    @Test
    void theMoveToTheRelaySucceeds() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            learned(relay);

            assertThat(relay.reloads()).singleElement()
                .satisfies(reload -> assertThat(reload.outcome()).isInstanceOf(Outcome.Succeeded.class));
        }
    }

    @Test
    void aMoveWhosePlayFailsAsTheRelayClosesPutsTheStationsOwnAddressBack() throws Exception {
        try (RelayRig relay = rig(favourite())) {
            playsByNumber(relay, 1);
            reportsDirect(relay, 1);
            Gate held = relay.rig.sonos.hold(Step.SET_URI, 1);
            relay.rig.sonos.failNext(Step.PLAY, 1, refused(Step.PLAY));
            relay.advance(Duration.ofSeconds(10));
            relay.supervisor.tick();
            held.awaitEntered();

            relay.supervisor.giveBack(Duration.ofMillis(20));
            held.release();
            relay.settle();

            assertThat(relay.loads()).containsSubsequence("load(1,relay,play)", "load(1,own,play)");
            assertThat(relay.rig.sonos.mediaNow(1)).startsWith("x-sonosapi-stream:global_svc_901");
            // The move that fell back says what the speaker said, not that the service failed.
            assertThat(relay.reloads()).extracting(reload -> String.valueOf(reload.outcome()))
                .anyMatch(outcome -> outcome.contains("CONFLICT")).noneMatch(outcome -> outcome.contains("INTERNAL"));
        }
    }
}
