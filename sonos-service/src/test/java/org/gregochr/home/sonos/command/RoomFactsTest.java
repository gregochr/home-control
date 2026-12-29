package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.ended;
import static org.gregochr.home.sonos.command.Rooms.judged;
import static org.gregochr.home.sonos.command.Rooms.listening;
import static org.gregochr.home.sonos.command.Rooms.load;
import static org.gregochr.home.sonos.command.Rooms.loaded;
import static org.gregochr.home.sonos.command.Rooms.nobody;
import static org.gregochr.home.sonos.command.Rooms.offline;
import static org.gregochr.home.sonos.command.Rooms.pressed;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.room;
import static org.gregochr.home.sonos.command.Rooms.seconds;
import static org.gregochr.home.sonos.command.Rooms.seen;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Ended;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.gregochr.home.sonos.command.Restore.Why;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.gregochr.home.sonos.command.Rooms.Room;
import org.junit.jupiter.api.Test;

/** What each thing learned of a room makes of its facts. */
class RoomFactsTest {

    private static Room moved() {
        return loaded(RoomEvent.By.MOVE, RELAY, true);
    }

    private static Room restored() {
        return moved().at(5, load(RoomEvent.By.RESTORE, DIRECT, false))
            .at(5, new RoomEvent.Answered(Delivery.ANSWERED, false));
    }

    /** Opening at 1 s, stopped at 2 s. */
    private static Room stopped(Room room, Restore.Evidence heard) {
        return room.at(1, report(RELAY, Doing.TRANSITIONING))
            .at(2, new RoomEvent.Report(seen(RELAY, Doing.STOPPED), heard, false));
    }

    @Test
    void aPlainPlayMakesADebtOnlyOnTheRelaysAddress() {
        assertThat(room().at(1, new RoomEvent.PlainPlay(KEY, RELAY, Loaded.RELAY)).owed().cause())
            .isEqualTo(Cause.PRESSED);
        assertThat(room().at(1, new RoomEvent.PlainPlay(KEY, DIRECT, Loaded.DIRECT)).owed()).isNull();
    }

    @Test
    void aPlainPlayOnTheStationsOwnAddressCountsOnlyWhileADebtForItIsOpen() {
        Room open = loaded(RoomEvent.By.MOVE, DIRECT, false)
            .at(9, new RoomEvent.PlainPlay(KEY, DIRECT, Loaded.DIRECT));
        assertThat(open.owed().cause()).isEqualTo(Cause.PRESSED);
        assertThat(open.owed().madeAt()).isEqualTo(seconds(9));
        assertThat(loaded(RoomEvent.By.MOVE, DIRECT, false)
            .at(9, new RoomEvent.PlainPlay("other", DIRECT, Loaded.DIRECT)).owed().cause()).isEqualTo(Cause.LOADED);
    }

    @Test
    void whatExcusesAStopForItsCauseEndsWithAnAnsweredRestore() {
        Room answered = room().at(0, judged(Cause.STATION_FAILED, 1)).at(1, load(RoomEvent.By.RESTORE, DIRECT, false))
            .at(1, new RoomEvent.Answered(Delivery.ANSWERED, false));
        Room refused = room().at(0, judged(Cause.STATION_FAILED, 1)).at(1, load(RoomEvent.By.RESTORE, DIRECT, false))
            .at(1, new RoomEvent.Answered(Delivery.ANSWERED, true));

        assertThat(answered.owed().restored()).isTrue();
        assertThat(refused.owed().restored()).isFalse();
        assertThat(stopped(refused, listening()).facts().last()).isEqualTo(Last.NONE);
        answered.at(1, judged(Cause.STATION_FAILED, 2));
        assertThat(answered.owed().restored()).isFalse();
        answered.at(1, load(RoomEvent.By.RESTORE, DIRECT, false))
            .at(1, new RoomEvent.Answered(Delivery.ANSWERED, false));
        assertThat(stopped(answered, listening()).facts().last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void aRestoreKeepsTheAgeCountsATryAndWaitsLonger() {
        Restore.Owed owed = restored().owed();

        assertThat(owed.cause()).isEqualTo(Cause.LOADED);
        assertThat(owed.madeAt()).isZero();
        assertThat(owed.from()).isEqualTo(seconds(5));
        assertThat(owed.tries()).isEqualTo(1);
        assertThat(owed.due()).isEqualTo(seconds(25));
    }

    @Test
    void aSendThatCertainlyNeverArrivedGivesTheWholeDebtBack() {
        Room room = restored();
        Restore.Owed owed = room.owed();

        room.at(30, load(RoomEvent.By.RESTORE, DIRECT, false)).at(30, new RoomEvent.Answered(null, false));

        assertThat(room.owed()).isEqualTo(owed);
    }

    @Test
    void aRefusedLoadCountsItsTryAndIsNotWaitedFor() {
        Room room = moved().at(5, load(RoomEvent.By.RESTORE, DIRECT, false))
            .at(6, new RoomEvent.Answered(Delivery.ANSWERED, true));

        assertThat(room.owed().tries()).isEqualTo(1);
        assertThat(room.owed().due()).isEqualTo(seconds(6));
    }

    @Test
    void anUnansweredAddressThatLandsMakesADebtOfItsOwnOnce() {
        Room room = room().at(0, load(RoomEvent.By.MOVE, RELAY, false))
            .at(0, new RoomEvent.Answered(Delivery.UNSURE, false)).at(40, report(RELAY, Doing.STOPPED));

        assertThat(room.owed().madeAt()).isEqualTo(seconds(40));
        assertThat(room.owed().delivery()).isEqualTo(Delivery.ANSWERED);
        assertThat(room.at(50, report(RELAY, Doing.STOPPED)).owed().madeAt()).isEqualTo(seconds(40));
        assertThat(room().at(0, load(RoomEvent.By.MOVE, RELAY, false))
            .at(0, new RoomEvent.Answered(Delivery.UNSURE, false))
            .at(40, new RoomEvent.Read(seen(RELAY, Doing.STOPPED))).owed().madeAt()).isEqualTo(seconds(40));
    }

    @Test
    void oneJudgementMakesADebtOnceAndSilenceOrResignationForbidIt() {
        Room room = room().at(1, judged(Cause.LISTENER_LOST, 7));
        Restore.Owed owed = room.owed();

        assertThat(room.at(9, judged(Cause.LISTENER_LOST, 7)).owed()).isEqualTo(owed);
        assertThat(room.at(20, judged(Cause.STATION_FAILED, 8)).owed().madeAt()).isEqualTo(owed.madeAt());
        assertThat(room.owed().cause()).isEqualTo(Cause.STATION_FAILED);
        assertThat(room().at(0, new RoomEvent.Press(false, true)).at(1, judged(Cause.LEFT_OVER, 1)).owed()).isNull();
        assertThat(room().at(0, new RoomEvent.Left(Why.GAVE_UP, 0)).at(1, judged(Cause.LEFT_OVER, 1)).owed()).isNull();
        assertThat(room().at(0, new RoomEvent.Left(Why.EXPIRED, 0)).at(1, offline(Doing.PLAYING)).owed()).isNull();
        assertThat(room().at(0, new RoomEvent.Left(Why.EXPIRED, 0)).at(1, new RoomEvent.Press(true, true))
            .at(2, judged(Cause.LEFT_OVER, 1)).owed()).isNotNull();
    }

    @Test
    void aDebtThatHasSoundedSinceItWasMadeStartsItsAgeAgain() {
        Room room = room().at(0, judged(Cause.STATION_FAILED, 1))
            .at(10, report(RELAY, Doing.PLAYING, ended(Ended.NONE)));
        assertThat(room.at(20, judged(Cause.LISTENER_LOST, 2)).owed().madeAt()).isZero();

        room.at(30, report(RELAY, Doing.PLAYING, Rooms.oldListener()));

        assertThat(room.at(40, judged(Cause.LISTENER_LOST, 3)).owed().madeAt()).isEqualTo(seconds(40));
        assertThat(room.owed().tries()).isZero();
    }

    @Test
    void aRestoresWaitIsNotCutShortByALaterEvent() {
        Restore.Owed owed = restored().at(6, judged(Cause.LISTENER_LOST, 1)).owed();

        assertThat(owed.due()).isEqualTo(seconds(25));
        assertThat(owed.from()).isEqualTo(seconds(6));
    }

    @Test
    void onlyARoomPlayingOrOpeningOurStationIsOwedForGoingOutOfReach() {
        assertThat(room().at(1, offline(Doing.PLAYING)).owed().cause()).isEqualTo(Cause.OUT_OF_REACH);
        assertThat(room().at(1, offline(Doing.TRANSITIONING)).owed()).isNotNull();
        assertThat(room().at(1, offline(Doing.STOPPED)).owed()).isNull();
        assertThat(room().at(1, new RoomEvent.Offline(KEY, null, Loaded.RELAY, Doing.PLAYING)).owed()).isNull();
        assertThat(restored().at(9, offline(Doing.PLAYING)).owed().madeAt()).isZero();
    }

    @Test
    void theFirstWordAfterASpellDatesTheDebtAndTheNextDoesNot() {
        Room room = room().at(1, offline(Doing.PLAYING)).at(100, new RoomEvent.Read(seen(RELAY, Doing.STOPPED)));

        assertThat(room.owed().from()).isEqualTo(seconds(100));
        assertThat(room.owed().due()).isEqualTo(seconds(110));
        assertThat(room.at(120, new RoomEvent.Read(seen(RELAY, Doing.STOPPED))).owed().from())
            .isEqualTo(seconds(100));
    }

    @Test
    void shutdownOwesOnlyARoomSoundingOneOfOurAddressesWithNothingOwed() {
        RoomEvent closing = new RoomEvent.Closing(KEY, RELAY, Loaded.RELAY);

        assertThat(room().at(1, report(RELAY, Doing.PLAYING)).at(2, closing).owed().cause())
            .isEqualTo(Cause.HANDED_BACK);
        assertThat(room().at(1, report(RELAY, Doing.STOPPED)).at(2, closing).owed()).isNull();
        assertThat(room().at(1, report(ALBUM, Doing.PLAYING))
            .at(2, new RoomEvent.Closing(KEY, null, Loaded.RELAY)).owed()).isNull();
        assertThat(room().at(1, report(RELAY, Doing.PLAYING)).at(1, new RoomEvent.Press(false, true)).at(2, closing)
            .owed()).isNull();
        assertThat(moved().at(2, closing).owed().cause()).isEqualTo(Cause.LOADED);
    }

    @Test
    void aPauseOrAStopReportedIsAPersonsButForTheStopsNobodyMade() {
        assertThat(moved().at(1, report(RELAY, Doing.PAUSED)).facts().last()).isEqualTo(Last.SILENCE);
        assertThat(stopped(pressed(), nobody()).facts().last()).isEqualTo(Last.SILENCE);
        assertThat(stopped(moved(), nobody()).facts().last()).isEqualTo(Last.NONE);
        assertThat(stopped(moved(), listening()).facts().last()).isEqualTo(Last.SILENCE);
        assertThat(stopped(room().at(0, judged(Cause.STATION_FAILED, 1)), listening()).facts().last())
            .isEqualTo(Last.NONE);
        assertThat(stopped(room().at(0, judged(Cause.LEFT_OVER, 1)), listening()).facts().last()).isEqualTo(Last.NONE);
        assertThat(stopped(room().at(0, judged(Cause.LISTENER_LOST, 1)), ended(Ended.STUCK)).facts().last())
            .isEqualTo(Last.NONE);
        assertThat(stopped(room().at(0, judged(Cause.LISTENER_LOST, 1)), ended(Ended.BY_SPEAKER)).facts().last())
            .isEqualTo(Last.SILENCE);
        assertThat(stopped(room().at(0, offline(Doing.PLAYING)), listening()).facts().last()).isEqualTo(Last.NONE);
    }

    @Test
    void ourOwnLoadsStopAndAStopWithNothingBeforeItAreNobodys() {
        Room room = pressed().at(1, report(RELAY, Doing.TRANSITIONING))
            .at(2, new RoomEvent.Report(seen(RELAY, Doing.STOPPED), nobody(), true));

        assertThat(room.facts().last()).isEqualTo(Last.MUSIC);
        assertThat(room.at(3, report(RELAY, Doing.STOPPED)).facts().last()).isEqualTo(Last.MUSIC);
    }

    @Test
    void aSecondStopAfterAPressUsesUpTheOneThatMayBeUndone() {
        Room room = stopped(pressed(), nobody());
        assertThat(room.facts().quickStop()).isTrue();

        room.at(5, report(RELAY, Doing.TRANSITIONING)).at(6, report(RELAY, Doing.STOPPED));

        assertThat(room.facts().quickStop()).isFalse();
    }

    @Test
    void aStopMayBeUndoneOnlyAsTheWordsSay() {
        assertThat(pressed().at(1, report(RELAY, Doing.PAUSED)).facts().quickStop()).isFalse();
        assertThat(pressed().at(31, report(RELAY, Doing.TRANSITIONING)).at(31, report(RELAY, Doing.STOPPED)).facts()
            .quickStop()).isFalse();
        Room heard = pressed().at(1, report(RELAY, Doing.PLAYING, listening()))
            .at(2, report(RELAY, Doing.STOPPED));
        assertThat(heard.facts().quickStop()).isFalse();
        assertThat(room().at(1, report(RELAY, Doing.TRANSITIONING)).at(2, report(RELAY, Doing.STOPPED)).facts()
            .quickStop()).isFalse();
        assertThat(pressed().at(2, new RoomEvent.Press(false, true)).facts().quickStop()).isFalse();
    }

    @Test
    void aStartSeenInTheAppIsMusicAgain() {
        Room room = moved().at(1, report(RELAY, Doing.PAUSED)).at(2, report(ALBUM, Doing.PLAYING));

        assertThat(room.facts().last()).isEqualTo(Last.MUSIC);
    }

    @Test
    void playingWithNobodyConnectedIsNotHeard() {
        assertThat(RoomFacts.heard(seen(RELAY, Doing.PLAYING), nobody())).isFalse();
        assertThat(RoomFacts.heard(seen(RELAY, Doing.PLAYING), listening())).isTrue();
        assertThat(RoomFacts.heard(seen(ALBUM, Doing.PLAYING), nobody())).isTrue();
        assertThat(RoomFacts.heard(seen(ALBUM, Doing.STOPPED), nobody())).isFalse();
    }

    @Test
    void aReportOfSoundPaysButNotForARoomThatNoLongerLeads() {
        assertThat(moved().at(1, report(RELAY, Doing.PLAYING, listening())).owed()).isNull();
        assertThat(moved().at(1, new RoomEvent.Regrouped(false))
            .at(2, report(ALBUM, Doing.PLAYING)).owed()).isNotNull();
    }

    @Test
    void theHeirTakesTheDebtTheOlderAgeAndTheLaterIntent() {
        RoomFacts from = moved().at(3, new RoomEvent.Press(false, true)).facts();

        Room heir = room().at(10, new RoomEvent.Inherit(from));

        assertThat(heir.owed()).isEqualTo(from.owed());
        assertThat(heir.facts().last()).isEqualTo(Last.SILENCE);
        Room own = room().at(20, new RoomEvent.Press(true, true)).at(21, new RoomEvent.Inherit(from));
        assertThat(own.facts().last()).isEqualTo(Last.MUSIC);
        assertThat(own.owed()).isEqualTo(from.owed());
        Room same = loaded(RoomEvent.By.MOVE, RELAY, false).at(4, load(RoomEvent.By.RESTORE, DIRECT, false))
            .at(10, new RoomEvent.Inherit(from));
        assertThat(same.owed().tries()).isEqualTo(1);
        assertThat(same.owed().madeAt()).isZero();
    }

    @Test
    void endingADebtWritesDownOnlyWhatItShould() {
        assertThat(moved().at(9, new RoomEvent.Left(Why.PAID, 9)).owed()).isNull();
        assertThat(moved().at(9, new RoomEvent.Left(Why.STOPPED_BY_PERSON, 9)).facts().last()).isEqualTo(Last.SILENCE);
        assertThat(moved().at(9, new RoomEvent.Press(true, true)).at(9, new RoomEvent.Left(Why.PAUSED, 8)).facts()
            .last()).isEqualTo(Last.MUSIC);
        assertThat(moved().at(9, new RoomEvent.Left(Why.CHOSEN_ELSE, 9)).facts().last()).isEqualTo(Last.NONE);
    }
}
