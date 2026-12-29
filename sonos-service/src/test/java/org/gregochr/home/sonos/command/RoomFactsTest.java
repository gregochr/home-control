package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.OTHER;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.ended;
import static org.gregochr.home.sonos.command.Rooms.judged;
import static org.gregochr.home.sonos.command.Rooms.listening;
import static org.gregochr.home.sonos.command.Rooms.load;
import static org.gregochr.home.sonos.command.Rooms.loaded;
import static org.gregochr.home.sonos.command.Rooms.look;
import static org.gregochr.home.sonos.command.Rooms.nobody;
import static org.gregochr.home.sonos.command.Rooms.offline;
import static org.gregochr.home.sonos.command.Rooms.plainPlay;
import static org.gregochr.home.sonos.command.Rooms.pressed;
import static org.gregochr.home.sonos.command.Rooms.read;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.room;
import static org.gregochr.home.sonos.command.Rooms.seconds;
import static org.gregochr.home.sonos.command.Rooms.seen;

import java.util.List;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Observation;
import org.gregochr.home.sonos.command.Restore.Ended;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.gregochr.home.sonos.command.Restore.Why;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.gregochr.home.sonos.command.Rooms.Room;
import org.junit.jupiter.api.Test;

/** What a press, a report and a judgement make of a room's facts. */
class RoomFactsTest {

    private static Room moved() {
        return loaded(RoomEvent.By.MOVE, RELAY, true);
    }

    private static Room restored() {
        return moved().at(5, load(RoomEvent.By.RESTORE, DIRECT, false)).answered(5, Delivery.ANSWERED, false);
    }

    /** Opening at 1 s, stopped at 2 s: reported, and read so, as a stop just after a load has to be. */
    private static Room stopped(Room room, Restore.Evidence heard) {
        return room.at(1, report(RELAY, Doing.TRANSITIONING)).reports(2, RELAY, Doing.STOPPED, heard)
            .reads(2, RELAY, Doing.STOPPED, heard);
    }

    private static Room restoreSent(Room room, long second) {
        return room.at(second, load(RoomEvent.By.RESTORE, DIRECT, false));
    }

    @Test
    void whatExcusesAStopForItsCauseEndsWithAnAnsweredRestore() {
        Room answered = restoreSent(room().at(0, judged(Cause.STATION_FAILED, 0)), 1)
            .answered(1, Delivery.ANSWERED, false);
        Room refused = restoreSent(room().at(0, judged(Cause.STATION_FAILED, 0)), 1)
            .answered(1, Delivery.ANSWERED, true);

        assertThat(answered.owed().restored()).isTrue();
        assertThat(refused.owed().restored()).isFalse();
        assertThat(stopped(refused, listening()).facts().last()).isEqualTo(Last.NONE);
        answered.at(1, judged(Cause.STATION_FAILED, 1));
        assertThat(answered.owed().restored()).isFalse();
        restoreSent(answered, 1).answered(1, Delivery.ANSWERED, false);
        assertThat(stopped(answered, listening()).facts().last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void oneJudgementMakesADebtOnceAndAReachedSilenceOrResignationForbidIt() {
        Room room = room().at(1, judged(Cause.LISTENER_LOST, 1));
        Restore.Owed owed = room.owed();
        RoomEvent again = judged(Cause.LISTENER_LOST, 1);

        assertThat(room.at(9, again).owed().madeAt()).isEqualTo(owed.madeAt());
        // Alive since it was made: its age starts again.
        assertThat(room.at(20, judged(Cause.STATION_FAILED, 20)).owed().madeAt()).isEqualTo(seconds(20));
        assertThat(room.owed().cause()).isEqualTo(Cause.STATION_FAILED);
        assertThat(room().pressed(0, false).at(1, judged(Cause.LEFT_OVER, 1)).owed()).isNull();
        assertThat(room().refused(0, false).at(1, judged(Cause.LEFT_OVER, 1)).owed()).isNotNull();
        Room gaveUp = room().at(0, judged(Cause.LEFT_OVER, 0)).left(0, Why.GAVE_UP, 0);
        assertThat(gaveUp.at(1, judged(Cause.LEFT_OVER, 1)).owed()).isNull();
        Room expired = room().at(0, judged(Cause.LEFT_OVER, 0)).left(0, Why.EXPIRED, 0);
        assertThat(expired.at(1, offline(Doing.PLAYING)).owed()).isNull();
        assertThat(expired.pressed(1, true).at(2, judged(Cause.LEFT_OVER, 2)).owed()).isNotNull();
    }

    @Test
    void aResignedRoomIsOwedAgainOnceItsAddressChangesOrItSoundsOrIsStarted() {
        java.util.function.Supplier<Room> resigned = () -> room().at(0, report(RELAY, Doing.STOPPED))
            .at(0, judged(Cause.LEFT_OVER, 0)).left(1, Why.GAVE_UP, 1);

        assertThat(resigned.get().facts().resigned()).isTrue();
        assertThat(resigned.get().at(2, report(RELAY, Doing.STOPPED)).facts().resigned()).isTrue();
        assertThat(resigned.get().at(2, report(ALBUM, Doing.STOPPED)).facts().resigned()).isFalse();
        assertThat(resigned.get().at(2, new RoomEvent.SoundBegins(seen(RELAY, Doing.PLAYING), listening())).facts()
            .resigned()).isFalse();
        assertThat(resigned.get().at(2, new RoomEvent.SoundBegins(seen(RELAY, Doing.STOPPED), listening())).facts()
            .resigned()).isTrue();
        assertThat(resigned.get().refused(2, false).at(3, report(RELAY, Doing.PLAYING)).facts().resigned()).isFalse();
    }

    @Test
    void aJudgementOfSomethingOlderThanTheDebtChangesNothing() {
        Room room = room().at(0, judged(Cause.STATION_FAILED, 0)).at(20, load(RoomEvent.By.PRESS, RELAY, false));
        Restore.Owed owed = room.owed();

        assertThat(room.at(40, judged(Cause.LISTENER_LOST, 19)).owed()).isEqualTo(owed);
        assertThat(room.at(41, judged(Cause.LISTENER_LOST, 20)).owed().cause()).isEqualTo(Cause.LISTENER_LOST);
    }

    @Test
    void aStopBetweenTheLossAndItsJudgementIsSilenceAndNoDebt() {
        Room room = room().at(0, report(RELAY, Doing.PLAYING)).at(10, report(RELAY, Doing.STOPPED))
            .at(35, judged(Cause.LISTENER_LOST, 5));

        assertThat(room.owed()).isNull();
        assertThat(room.facts().last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void aJudgedDebtCountsFromWhenTheThingHappened() {
        Restore.Owed owed = room().at(35, judged(Cause.LISTENER_LOST, 5)).owed();

        assertThat(owed.from()).isEqualTo(seconds(5));
        assertThat(owed.due()).isEqualTo(seconds(5));
        assertThat(owed.madeAt()).isEqualTo(seconds(5));
    }

    @Test
    void aDebtThatHasSoundedSinceItWasMadeStartsItsAgeAgain() {
        Room room = room().at(0, judged(Cause.STATION_FAILED, 0))
            .reports(10, RELAY, Doing.PLAYING, ended(Ended.NONE));
        assertThat(room.at(20, judged(Cause.LISTENER_LOST, 20)).owed().madeAt()).isEqualTo(seconds(20));

        room.reports(30, RELAY, Doing.PLAYING, Rooms.oldListener());

        assertThat(room.at(40, judged(Cause.LISTENER_LOST, 40)).owed().madeAt()).isEqualTo(seconds(40));
        assertThat(room.owed().tries()).isZero();
    }

    @Test
    void aRestoresWaitIsNotCutShortByALaterEventButEndsWithItsDebt() {
        Restore.Owed owed = restored().at(6, judged(Cause.LISTENER_LOST, 6)).owed();

        assertThat(owed.due()).isEqualTo(seconds(25));
        assertThat(owed.from()).isEqualTo(seconds(6));
        Room paid = restored().left(9, Why.PAID, 9);
        assertThat(paid.facts().restoreUntil()).isEqualTo(RoomFacts.NEVER);
        assertThat(paid.at(10, judged(Cause.LISTENER_LOST, 10)).owed().due()).isEqualTo(seconds(10));
    }

    @Test
    void onlyARoomPlayingOrOpeningOurStationIsOwedForGoingOutOfReach() {
        assertThat(room().at(1, offline(Doing.PLAYING)).owed().cause()).isEqualTo(Cause.OUT_OF_REACH);
        assertThat(room().at(1, offline(Doing.TRANSITIONING)).owed()).isNotNull();
        assertThat(room().at(1, offline(Doing.STOPPED)).owed()).isNull();
        assertThat(room().at(1, new RoomEvent.Offline(KEY, null, Loaded.RELAY, Doing.PLAYING,
            Rooms.NOW)).owed()).isNull();
        assertThat(restored().at(9, offline(Doing.PLAYING)).owed().madeAt()).isEqualTo(seconds(9));
        assertThat(room().refused(0, false).at(1, offline(Doing.PLAYING)).owed()).isNotNull();
    }

    @Test
    void theFirstWordAfterASpellDatesTheDebtAndTheNextDoesNot() {
        Room room = room().at(1, offline(Doing.PLAYING)).at(100, read(RELAY, Doing.STOPPED));

        assertThat(room.owed().from()).isEqualTo(seconds(100));
        assertThat(room.owed().due()).isEqualTo(seconds(110));
        assertThat(room.at(120, read(RELAY, Doing.STOPPED)).owed().from()).isEqualTo(seconds(100));
    }

    @Test
    void evidenceCountedFromAnotherMomentIsNoEvidence() {
        Room room = room().at(1, offline(Doing.PLAYING))
            .at(100, new RoomEvent.Seen(seen(RELAY, Doing.PLAYING), listening(), RoomEvent.From.REPORT, false));

        assertThat(room.owed()).isNotNull();
        assertThat(room.reports(101, RELAY, Doing.PLAYING, listening()).owed()).isNull();
    }

    @Test
    void shutdownOwesOnlyARoomSoundingOneOfOurAddressesWithNothingOwed() {
        RoomEvent closing = new RoomEvent.Closing(KEY, RELAY, Loaded.RELAY, Rooms.NOW);

        assertThat(room().at(1, report(RELAY, Doing.PLAYING)).at(2, closing).owed().cause())
            .isEqualTo(Cause.HANDED_BACK);
        assertThat(room().at(1, report(RELAY, Doing.STOPPED)).at(2, closing).owed()).isNull();
        assertThat(room().at(1, report(ALBUM, Doing.PLAYING))
            .at(2, new RoomEvent.Closing(KEY, null, Loaded.RELAY, Rooms.NOW)).owed()).isNull();
        assertThat(room().at(1, report(RELAY, Doing.PLAYING)).pressed(1, false).at(2, closing).owed()).isNull();
        assertThat(moved().at(2, closing).owed().cause()).isEqualTo(Cause.LOADED);
    }

    @Test
    void aPauseOrAStopReportedIsAPersonsButForTheStopsNobodyMade() {
        assertThat(moved().at(31, report(RELAY, Doing.PAUSED)).facts().last()).isEqualTo(Last.SILENCE);
        assertThat(stopped(pressed(), nobody()).facts().last()).isEqualTo(Last.SILENCE);
        assertThat(stopped(moved(), nobody()).facts().last()).isEqualTo(Last.NONE);
        assertThat(stopped(moved(), listening()).facts().last()).isEqualTo(Last.SILENCE);
        assertThat(stopped(room().at(0, judged(Cause.STATION_FAILED, 0)), listening()).facts().last())
            .isEqualTo(Last.NONE);
        assertThat(stopped(room().at(0, judged(Cause.LEFT_OVER, 0)), listening()).facts().last()).isEqualTo(Last.NONE);
        assertThat(stopped(room().at(0, judged(Cause.LISTENER_LOST, 0)), ended(Ended.STUCK)).facts().last())
            .isEqualTo(Last.NONE);
        assertThat(stopped(room().at(0, judged(Cause.LISTENER_LOST, 0)), ended(Ended.BY_SPEAKER)).facts().last())
            .isEqualTo(Last.SILENCE);
        assertThat(stopped(room().at(0, offline(Doing.PLAYING)), listening()).facts().last()).isEqualTo(Last.NONE);
    }

    @Test
    void ourOwnLoadsStopLastsUntilItsPlayIsAnswered() {
        Room out = room().pressed(0, true).at(0, load(RoomEvent.By.PRESS, RELAY, false))
            .at(31, report(RELAY, Doing.TRANSITIONING)).at(32, report(RELAY, Doing.STOPPED));

        assertThat(out.facts().last()).isEqualTo(Last.MUSIC);
        // Without an answer the first stop on that address is still our load's; the next is someone's.
        out.answered(33, Delivery.UNSURE, false).at(34, report(RELAY, Doing.TRANSITIONING))
            .at(35, report(RELAY, Doing.STOPPED));
        assertThat(out.facts().last()).isEqualTo(Last.MUSIC);
        assertThat(out.at(36, report(RELAY, Doing.TRANSITIONING)).at(37, report(RELAY, Doing.STOPPED)).facts().last())
            .isEqualTo(Last.SILENCE);
    }

    @Test
    void aSecondStopAfterAPressUsesUpTheOneThatMayBeUndone() {
        Room room = stopped(pressed(), nobody());
        assertThat(room.facts().quickStop()).isTrue();

        room.at(5, report(RELAY, Doing.TRANSITIONING)).at(6, report(RELAY, Doing.STOPPED))
            .at(6, read(RELAY, Doing.STOPPED));

        assertThat(room.facts().quickStop()).isFalse();
    }

    @Test
    void aStopMayBeUndoneOnlyAsTheWordsSay() {
        assertThat(pressed().at(1, report(RELAY, Doing.PAUSED)).facts().quickStop()).isFalse();
        assertThat(pressed().at(31, report(RELAY, Doing.TRANSITIONING)).at(31, report(RELAY, Doing.STOPPED)).facts()
            .quickStop()).isFalse();
        Room heard = pressed().reports(1, RELAY, Doing.PLAYING, listening()).at(2, report(RELAY, Doing.STOPPED));
        assertThat(heard.facts().quickStop()).isFalse();
        assertThat(room().at(1, report(RELAY, Doing.TRANSITIONING)).at(2, report(RELAY, Doing.STOPPED)).facts()
            .quickStop()).isFalse();
        assertThat(pressed().refused(2, false).at(3, report(RELAY, Doing.TRANSITIONING))
            .at(4, report(RELAY, Doing.STOPPED)).facts().quickStop()).isFalse();
    }

    @Test
    void aPlayInARoomWithSoundIsHeardAtThePress() {
        Room room = room().at(0, new RoomEvent.Press(true, true, false)).ran(0, RoomEvent.Did.PLAYED)
            .at(0, plainPlay(RELAY)).answered(0, Delivery.ANSWERED, false);

        assertThat(room.facts().heardAt()).isZero();
        room.at(1, report(RELAY, Doing.TRANSITIONING)).at(14, read(RELAY, Doing.STOPPED));
        assertThat(room.decide(14, seen(RELAY, Doing.STOPPED), nobody()))
            .isEqualTo(new Restore.Leave(Why.SILENCED));
    }

    @Test
    void theLastPressIsTheLatestPressedAndItCountsFromWhenItRan() {
        Room late = room().refused(0, false).at(1, new RoomEvent.Press(true, false, false));
        long play = late.press();
        late.at(2, new RoomEvent.PressRan(1, RoomEvent.Did.PAUSED));
        assertThat(late.facts().last()).isEqualTo(Last.MUSIC);

        // A stop between the press and its run: the run is the later.
        Room toggle = room().at(0, report(RELAY, Doing.PLAYING)).at(10, new RoomEvent.Press(false, false, false))
            .at(11, report(RELAY, Doing.STOPPED)).ran(12, RoomEvent.Did.PLAYED);
        assertThat(toggle.facts().last()).isEqualTo(Last.MUSIC);
        assertThat(play).isPositive();
    }

    @Test
    void threeCompeteAndThePauseIsTheLastPress() {
        Room room = room().at(0, report(RELAY, Doing.PLAYING)).at(12, new RoomEvent.Press(false, false, false));
        long toggle = room.press();
        room.refused(13, false).at(14, report(RELAY, Doing.STOPPED))
            .at(15, new RoomEvent.PressRan(toggle, RoomEvent.Did.PLAYED)).at(16, report(RELAY, Doing.PLAYING));

        assertThat(room.facts().last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void aStartSeenInTheAppIsMusicAgain() {
        assertThat(moved().at(31, report(RELAY, Doing.PAUSED)).at(32, report(OTHER, Doing.PLAYING)).facts().last())
            .isEqualTo(Last.MUSIC);
        assertThat(moved().at(31, report(RELAY, Doing.PLAYING)).at(32, report(OTHER, Doing.PLAYING)).facts().last())
            .isEqualTo(Last.NONE);
    }

    @Test
    void afterOurPauseAStartNeedsAStopOrPauseSeenSinceItRan() {
        Room opening = room().at(0, report(RELAY, Doing.STOPPED)).at(1, report(RELAY, Doing.TRANSITIONING))
            .pressed(3, false).at(4, report(RELAY, Doing.PLAYING));
        assertThat(opening.facts().last()).isEqualTo(Last.SILENCE);
        assertThat(opening.at(5, report(RELAY, Doing.PAUSED)).at(6, report(RELAY, Doing.PLAYING)).facts().last())
            .isEqualTo(Last.MUSIC);
    }

    @Test
    void afterARefusedPauseARebufferingRoomIsNoStartAndAReadCounts() {
        Room playing = room().at(0, report(RELAY, Doing.PLAYING)).refused(10, false)
            .at(11, report(RELAY, Doing.TRANSITIONING)).at(12, report(RELAY, Doing.PLAYING));
        assertThat(playing.facts().last()).isEqualTo(Last.SILENCE);
        Room read = room().at(0, report(RELAY, Doing.PLAYING)).refused(10, false)
            .at(11, read(RELAY, Doing.STOPPED)).at(12, report(RELAY, Doing.PLAYING));
        assertThat(read.facts().last()).isEqualTo(Last.MUSIC);
    }

    @Test
    void aWaitingCommandOrAFirstWordIsNoStart() {
        Room waiting = room().at(0, report(RELAY, Doing.STOPPED)).refused(1, false)
            .at(2, new RoomEvent.Waiting(true)).at(2, new RoomEvent.Waiting(true))
            .at(3, new RoomEvent.Waiting(false)).at(4, report(RELAY, Doing.PLAYING));
        assertThat(waiting.facts().last()).isEqualTo(Last.SILENCE);
        assertThat(waiting.facts().commandWaiting()).isTrue();
        assertThat(waiting.at(5, new RoomEvent.Waiting(false)).at(5, new RoomEvent.Waiting(false)).facts()
            .commandWaiting()).isFalse();
        Room away = room().at(0, report(RELAY, Doing.STOPPED)).refused(1, false).at(2, offline(Doing.STOPPED))
            .at(3, report(RELAY, Doing.PLAYING));
        assertThat(away.facts().last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void aReportedPauseOrStopAfterAnUnreachedPauseSaysItReached() {
        Room paused = pressed().refused(3, false);
        assertThat(paused.facts().reached()).isFalse();
        assertThat(paused.at(34, report(RELAY, Doing.PAUSED)).facts().reached()).isTrue();
        assertThat(pressed().refused(3, false).at(34, report(RELAY, Doing.STOPPED)).facts().reached()).isTrue();
    }

    @Test
    void soundIsOursAndOnTheRelayOnlyWithAListenerSentAudio() {
        assertThat(RoomFacts.heard(seen(RELAY, Doing.PLAYING), nobody())).isFalse();
        assertThat(RoomFacts.heard(seen(RELAY, Doing.PLAYING), listening())).isTrue();
        assertThat(RoomFacts.heard(seen(DIRECT, Doing.PLAYING), nobody())).isTrue();
        assertThat(RoomFacts.heard(seen(ALBUM, Doing.PLAYING), nobody())).isFalse();
        assertThat(RoomFacts.heard(seen(DIRECT, Doing.STOPPED), nobody())).isFalse();
        assertThat(pressed().at(1, report(ALBUM, Doing.PLAYING)).facts().heardAt()).isEqualTo(RoomFacts.NEVER);
    }

    @Test
    void theStationsOwnAddressPaysEveryCause() {
        for (Cause cause : java.util.List.of(Cause.STATION_FAILED, Cause.LEFT_OVER)) {
            assertThat(room().at(0, judged(cause, 0)).at(5, report(DIRECT, Doing.PLAYING)).owed()).as("%s", cause)
                .isNull();
        }
        assertThat(room().at(0, report(RELAY, Doing.PLAYING))
            .at(1, new RoomEvent.Closing(KEY, RELAY, Loaded.RELAY, Rooms.NOW))
            .at(2, report(DIRECT, Doing.PLAYING)).owed()).isNull();
    }

    @Test
    void aReportOfSoundPaysButNotForARoomThatNoLongerLeads() {
        assertThat(moved().reports(1, RELAY, Doing.PLAYING, listening()).owed()).isNull();
        assertThat(moved().at(1, new RoomEvent.Regrouped(false)).at(2, report(DIRECT, Doing.PLAYING)).owed())
            .isNotNull();
    }

    private static RoomEvent lost(Cause cause, long since, long sound) {
        return new RoomEvent.Judged(cause, seconds(since), KEY, RELAY, Loaded.RELAY,
            sound < 0 ? RoomFacts.NEVER : seconds(sound));
    }

    private static RoomEvent gone(long sound) {
        return new RoomEvent.Offline(KEY, RELAY, Loaded.RELAY, Doing.PLAYING,
            sound < 0 ? RoomFacts.NEVER : seconds(sound));
    }

    private static RoomEvent shut(long sound) {
        return new RoomEvent.Closing(KEY, RELAY, Loaded.RELAY, sound < 0 ? RoomFacts.NEVER : seconds(sound));
    }

    @Test
    void aLossMakesADebtOnlyOfARoomAliveInTheLastTenMinutesAndAsOldAsThat() {
        for (RoomEvent loss : List.of(lost(Cause.STATION_FAILED, 700, 100), lost(Cause.LISTENER_LOST, 700, 100),
                gone(100))) {
            assertThat(room().at(700, loss).owed().madeAt()).isEqualTo(seconds(100));
            assertThat(room().at(701, loss).owed()).isNull();
        }
        Room playing = room().at(0, report(RELAY, Doing.TRANSITIONING));
        assertThat(playing.at(700, shut(100)).owed().madeAt()).isEqualTo(seconds(100));
        assertThat(room().at(0, report(RELAY, Doing.TRANSITIONING)).at(701, shut(100)).owed()).isNull();
        assertThat(room().at(700, lost(Cause.STATION_FAILED, 700, -1)).owed()).isNull();
        // A new run heard it playing, and that is why it is judged at all.
        assertThat(room().at(700, lost(Cause.LEFT_OVER, 700, -1)).owed().madeAt()).isEqualTo(seconds(700));
    }

    @Test
    void aPressThatRanAStartALandingAndANewRunsFirstWordAreLifeToo() {
        assertThat(madeAt(room().pressed(100, true))).isEqualTo(seconds(100));
        assertThat(room().pressed(100, false).at(200, lost(Cause.LEFT_OVER, 200, -1)).owed()).isNull();
        Room started = room().pressed(0, false).at(50, report(RELAY, Doing.STOPPED))
            .at(100, report(RELAY, Doing.PLAYING));
        assertThat(madeAt(started)).isEqualTo(seconds(100));
        assertThat(madeAt(room().at(100, firstReport(Doing.PLAYING)))).isEqualTo(seconds(100));
        assertThat(madeAt(room().at(100, firstReport(Doing.TRANSITIONING)))).isEqualTo(seconds(100));
        assertThat(room().at(100, firstReport(Doing.STOPPED)).at(200, lost(Cause.STATION_FAILED, 200, -1)).owed())
            .isNull();
        Room landed = room().at(0, load(RoomEvent.By.PRESS, RELAY, false)).answered(0, Delivery.UNSURE, false)
            .left(1, Why.GAVE_UP, 1).at(100, report(RELAY, Doing.STOPPED));
        assertThat(landed.facts().aliveAt()).isEqualTo(seconds(100));
    }

    /** The age of the debt a station's failure at 200 makes, with no sound known to who tells of it. */
    private static long madeAt(Room room) {
        return room.at(200, lost(Cause.STATION_FAILED, 200, -1)).owed().madeAt();
    }

    private static RoomEvent firstReport(Doing doing) {
        return new RoomEvent.Seen(seen(RELAY, doing), nobody(), RoomEvent.From.REPORT, true);
    }

    @Test
    void anHeirWaitsForNoFirstWordOfTheOldLeader() {
        RoomFacts old = room().at(10, gone(10)).facts();

        Restore.Owed within = room().inherits(40, old).owed();
        Room away = room().at(30, new RoomEvent.Offline(KEY, null, Loaded.RELAY, Doing.STOPPED, RoomFacts.NEVER))
            .inherits(40, old);

        assertThat(within.from()).isEqualTo(seconds(40));
        assertThat(within.due()).isEqualTo(seconds(50));
        assertThat(within.madeAt()).isEqualTo(seconds(10));
        assertThat(away.owed().from()).isEqualTo(seconds(10));
        assertThat(away.owed().due()).isEqualTo(seconds(10) + Restore.OWED_FOR);
        assertThat(away.reports(100, RELAY, Doing.STOPPED, nobody()).owed().due()).isEqualTo(seconds(110));
    }

    /** What a member's facts make of it once it leads, and of what it says then. */
    private static RoomFacts leadingAfterAGroup(RoomFacts own) {
        RoomFacts group = moved().reports(1, RELAY, Doing.PLAYING, listening()).facts();
        return own.joining("1", group, new Mark(90, seconds(2)))
            .on(report(RELAY, Doing.PLAYING), new Mark(91, seconds(3)), 91)
            .on(new RoomEvent.Regrouped(true), new Mark(92, seconds(4)), 92);
    }

    private static RoomFacts says(RoomFacts facts, long seq, Doing doing) {
        return facts.on(report(RELAY, doing), new Mark(seq, seconds(seq)), seq);
    }

    @Test
    void theFirstWordOfAMemberComeToLeadIsAStateAndTheNextAChange() {
        RoomFacts heir = leadingAfterAGroup(RoomFacts.fresh());

        RoomFacts stopped = says(heir, 93, Doing.STOPPED);
        assertThat(stopped.last()).isNotEqualTo(Last.SILENCE);
        assertThat(says(says(stopped, 94, Doing.PLAYING), 95, Doing.STOPPED).last()).isEqualTo(Last.SILENCE);
        // One that never joined anybody said what it says for itself.
        RoomFacts alone = says(RoomFacts.fresh(), 1, Doing.PLAYING)
            .on(new RoomEvent.Regrouped(true), new Mark(2, seconds(2)), 2);
        assertThat(says(alone, 3, Doing.STOPPED).last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void whatARoomLastSaidIsNotCopiedToAJoinerOrAnHeirThatHasSaidSomething() {
        RoomFacts group = moved().reports(1, RELAY, Doing.PLAYING, listening()).facts();
        RoomFacts own = says(RoomFacts.fresh(), 1, Doing.PAUSED);

        assertThat(own.joining("1", group, new Mark(2, seconds(2))).said()).isEqualTo(Doing.PAUSED);
        assertThat(own.inheriting(group, new Mark(2, seconds(2))).said()).isEqualTo(Doing.PAUSED);
        assertThat(RoomFacts.fresh().inheriting(group, new Mark(2, seconds(2))).said()).isEqualTo(Doing.PLAYING);
    }

    /** Whether a load's time-out leaves it to land as a stop at its address, told what the room said around it. */
    private static boolean lands(Doing before, Doing between) {
        Room room = room().at(0, report(RELAY, before)).at(1, load(RoomEvent.By.PRESS, RELAY, false))
            .answered(2, Delivery.UNSURE, false);
        if (between != null) {
            room.at(33, report(RELAY, between));
        }
        room.at(34, report(RELAY, Doing.STOPPED));
        return room.facts().unanswered().isEmpty();
    }

    @Test
    void standingStoppedWhereItStoodWhenTheLoadWentOutIsNoLanding() {
        assertThat(lands(Doing.STOPPED, null)).isFalse();
        assertThat(lands(Doing.STOPPED, Doing.TRANSITIONING)).isTrue();
        assertThat(lands(Doing.PLAYING, null)).isTrue();
    }

    @Test
    void stoppedAtAnotherAddressWhenTheLoadWentOutIsNoStandingThere() {
        Room room = room().at(0, report(DIRECT, Doing.STOPPED)).at(1, load(RoomEvent.By.PRESS, RELAY, false))
            .answered(2, Delivery.UNSURE, false).at(34, report(RELAY, Doing.STOPPED));

        assertThat(room.facts().unanswered()).isEmpty();
    }

    /** Section 11: the first stop where a call is out is that call landing; a second one is a person's. */
    @Test
    void aStopWhereACallIsUnansweredIsItsLandingOnceOnly() {
        Room room = room().at(0, report(RELAY, Doing.PLAYING)).at(1, load(RoomEvent.By.PRESS, RELAY, true))
            .answered(2, Delivery.UNSURE, false).at(33, report(RELAY, Doing.STOPPED));
        assertThat(room.facts().unanswered()).isEmpty();
        assertThat(room.facts().last()).isNotEqualTo(Last.SILENCE);

        room.at(34, report(RELAY, Doing.TRANSITIONING)).at(35, report(RELAY, Doing.STOPPED));

        assertThat(room.facts().last()).isEqualTo(Last.SILENCE);
    }

    /** Section 4: what a room waits for, and what its speaker holds and will say, are its own, as what it said is. */
    @Test
    void whatAJoinerWaitsForAndWhatItsSpeakerHoldsStayItsOwn() {
        RoomFacts own = room().at(0, report(ALBUM, Doing.PAUSED)).at(1, new RoomEvent.Waiting(true))
            .at(2, new RoomEvent.Judging(true)).at(3, offline(Doing.PAUSED)).facts();
        RoomFacts group = room().at(0, report(RELAY, Doing.PLAYING)).at(1, new RoomEvent.Waiting(true))
            .at(1, new RoomEvent.Waiting(true)).pressed(4, false).facts();

        RoomFacts joined = own.joining("1", group, new Mark(99, seconds(10)));

        assertThat(joined)
            .extracting(RoomFacts::waiting, RoomFacts::judging, RoomFacts::awaitingWord, RoomFacts::wordAt,
                RoomFacts::address, RoomFacts::pauseExplains, RoomFacts::playExplains, RoomFacts::pausedSince,
                RoomFacts::followsSince, RoomFacts::missed)
            .containsExactly(own.waiting(), own.judging(), own.awaitingWord(), own.wordAt(), own.address(),
                own.pauseExplains(), own.playExplains(), own.pausedSince(), own.followsSince(), own.missed());
        assertThat(joined.last()).isEqualTo(Last.SILENCE);
    }

    /**
     * A load is answered, the speaker is reported stopped just after, and a read finds it moving: the read's doing,
     * address and delay as given.
     */
    private static Last afterAStopJustAfterTheAnswer(long stopped, RoomEvent then) {
        return room().pressed(0, true).at(0, load(RoomEvent.By.PRESS, RELAY, true)).answered(1, Delivery.ANSWERED, false)
            .at(2, report(RELAY, Doing.TRANSITIONING)).at(stopped, report(RELAY, Doing.STOPPED))
            .at(stopped + 1, then).facts().last();
    }

    /**
     * Version 3, section 3: a stop reported within 30 s of our load may be from before it; a read says, and a later
     * report that fits says too.
     */
    @Test
    void aStopReportedJustAfterOurLoadIsNotTakenUntilSomethingSaysSo() {
        assertThat(afterAStopJustAfterTheAnswer(30, read(RELAY, Doing.TRANSITIONING))).isEqualTo(Last.MUSIC);
        assertThat(afterAStopJustAfterTheAnswer(3, read(RELAY, Doing.PLAYING))).isEqualTo(Last.MUSIC);
        assertThat(afterAStopJustAfterTheAnswer(3, read(ALBUM, Doing.TRANSITIONING))).isEqualTo(Last.MUSIC);
        assertThat(afterAStopJustAfterTheAnswer(3, report(RELAY, Doing.TRANSITIONING))).isEqualTo(Last.MUSIC);
        // A read that finds it stopped, or one that fails: someone's. Later than 30 s it counts at once.
        assertThat(afterAStopJustAfterTheAnswer(3, read(RELAY, Doing.STOPPED))).isEqualTo(Last.SILENCE);
        assertThat(afterAStopJustAfterTheAnswer(3, look(Observation.none()))).isEqualTo(Last.SILENCE);
        assertThat(afterAStopJustAfterTheAnswer(31, read(RELAY, Doing.TRANSITIONING))).isEqualTo(Last.SILENCE);
    }
}
