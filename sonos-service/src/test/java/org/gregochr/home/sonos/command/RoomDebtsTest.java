package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.nobody;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.judged;
import static org.gregochr.home.sonos.command.Rooms.load;
import static org.gregochr.home.sonos.command.Rooms.loaded;
import static org.gregochr.home.sonos.command.Rooms.plainPlay;
import static org.gregochr.home.sonos.command.Rooms.pressed;
import static org.gregochr.home.sonos.command.Rooms.read;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.room;
import static org.gregochr.home.sonos.command.Rooms.seconds;
import static org.gregochr.home.sonos.command.Rooms.seen;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.gregochr.home.sonos.command.Restore.Why;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.gregochr.home.sonos.command.Rooms.Room;
import org.junit.jupiter.api.Test;

/** What loads, landings and groups make of what a room is owed. */
class RoomDebtsTest {

    private static Room moved() {
        return loaded(RoomEvent.By.MOVE, RELAY, true);
    }

    private static Room restored() {
        return moved().at(5, load(RoomEvent.By.RESTORE, DIRECT, false)).answered(5, Delivery.ANSWERED, false);
    }

    private static Room restoreSent(Room room, long second) {
        return room.at(second, load(RoomEvent.By.RESTORE, DIRECT, false));
    }

    @Test
    void aPlainPlayMakesADebtOnlyOnTheRelaysAddress() {
        assertThat(room().at(1, plainPlay(RELAY)).owed().cause()).isEqualTo(Cause.PRESSED);
        assertThat(room().at(1, plainPlay(DIRECT)).owed()).isNull();
    }

    @Test
    void aPlainPlayOnTheStationsOwnAddressCountsOnlyWhileADebtForItIsOpen() {
        Room open = loaded(RoomEvent.By.MOVE, DIRECT, false).at(9, plainPlay(DIRECT));
        assertThat(open.owed().cause()).isEqualTo(Cause.PRESSED);
        assertThat(open.owed().madeAt()).isEqualTo(seconds(9));
        assertThat(loaded(RoomEvent.By.MOVE, DIRECT, false)
            .at(9, new RoomEvent.PlainPlay("other", DIRECT, Loaded.DIRECT, RoomFacts.NEVER)).owed().cause())
            .isEqualTo(Cause.LOADED);
    }

    @Test
    void aPlayOfSomethingThatMakesNoDebtEndsOneAndNotesNoAddress() {
        Room room = moved().at(9, new RoomEvent.OtherPlayed());

        assertThat(room.owed()).isNull();
        assertThat(room.facts().unanswered()).isEmpty();
        assertThat(room().at(1, new RoomEvent.OtherPlayed()).owed()).isNull();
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

        restoreSent(room, 30).answered(30, null, false);

        assertThat(room.owed()).isEqualTo(owed);
    }

    @Test
    void whatARestoreUsedUpIsGivenBackWithASendThatNeverArrived() {
        Room room = pressed().at(1, report(RELAY, Doing.TRANSITIONING)).at(2, report(RELAY, Doing.STOPPED));
        assertThat(room.facts().quickStop()).isTrue();
        RoomFacts before = room.facts();

        restoreSent(room.restoring(3), 3).answered(3, null, false);

        assertThat(room.facts().quickStop()).isTrue();
        assertThat(room.facts().wish()).isEqualTo(before.wish());
        assertThat(room.owed()).isEqualTo(before.owed());
        assertThat(room.facts().restoreUntil()).isEqualTo(before.restoreUntil());
    }

    @Test
    void whatAPlainPlayChangedIsGivenBackWhenItNeverArrived() {
        Room room = restored();
        Restore.Owed owed = room.owed();

        room.at(9, plainPlay(RELAY)).answered(9, null, false);

        assertThat(room.owed()).isEqualTo(owed);
    }

    @Test
    void anAnswerForAnotherLoadOrASecondOneChangesNothing() {
        Room room = restored();
        long first = room.load();
        restoreSent(room, 30);
        RoomFacts sent = room.facts();

        room.at(31, new RoomEvent.Answered(first, null, false));

        assertThat(room.owed()).isEqualTo(sent.owed());
        room.answered(32, Delivery.ANSWERED, false);
        Restore.Owed answered = room.owed();
        room.answered(33, null, false);
        assertThat(room.owed()).isEqualTo(answered);
    }

    @Test
    void aRefusedLoadCountsItsTryAndIsNotWaitedFor() {
        Room room = restoreSent(moved(), 5).answered(6, Delivery.ANSWERED, true);

        assertThat(room.owed().tries()).isEqualTo(1);
        assertThat(room.owed().due()).isEqualTo(seconds(6));
    }

    @Test
    void anUnansweredAddressThatLandsMakesADebtAndItsOwnLoadKeepsAgeAndTries() {
        Room room = room().at(0, load(RoomEvent.By.MOVE, RELAY, false)).answered(0, Delivery.UNSURE, false)
            .at(40, report(RELAY, Doing.STOPPED));

        assertThat(room.owed().madeAt()).isZero();
        assertThat(room.owed().from()).isEqualTo(seconds(40));
        assertThat(room.owed().delivery()).isEqualTo(Delivery.ANSWERED);
        assertThat(room.at(50, report(RELAY, Doing.STOPPED)).owed().from()).isEqualTo(seconds(40));
        assertThat(room().at(0, load(RoomEvent.By.MOVE, RELAY, false)).answered(0, Delivery.UNSURE, false)
            .at(40, read(RELAY, Doing.STOPPED, 40)).owed().from()).isEqualTo(seconds(40));
    }

    private static Room landedStopped() {
        return room().pressed(0, true).at(0, new RoomEvent.LoadSent(RoomEvent.By.PRESS, Rooms.KEY, RELAY,
            Loaded.RELAY, ALBUM, false, 0)).answered(0, Delivery.UNSURE, false).at(40, report(RELAY, Doing.STOPPED));
    }

    private static boolean personsAt(Room room, long second) {
        return Restore.personsStop(room.facts(), room.owed(), room.counted(nobody()), seconds(second));
    }

    @Test
    void aLandedStopStaysOursAtLaterReads() {
        Room room = landedStopped().at(50, report(RELAY, Doing.STOPPED)).at(60, read(RELAY, Doing.STOPPED, 60));

        assertThat(room.facts().ownStop()).isTrue();
        assertThat(personsAt(room, 60)).isFalse();
    }

    @Test
    void aLandedStopThenPlayedAndStoppedInTheAppIsSilence() {
        Room room = landedStopped().at(100, report(RELAY, Doing.PLAYING)).at(110, report(RELAY, Doing.STOPPED));

        assertThat(room.facts().ownStop()).isFalse();
        assertThat(room.facts().last()).isEqualTo(RoomFacts.Last.SILENCE);
        assertThat(personsAt(room, 110)).isTrue();
    }

    @Test
    void theStopOfOurLoadUnderWayIsOursUntilSoundOrTheNextLoad() {
        Room stopped = loaded(RoomEvent.By.PRESS, RELAY, false);
        stopped.at(1, load(RoomEvent.By.PRESS, RELAY, false)).at(2, report(RELAY, Doing.STOPPED));
        assertThat(stopped.facts().ownStop()).isTrue();

        assertThat(landedStopped().at(50, load(RoomEvent.By.RESTORE, DIRECT, false)).facts().ownStop()).isFalse();
        assertThat(landedStopped().at(50, report(DIRECT, Doing.PLAYING)).facts().ownStop()).isFalse();
    }

    @Test
    void aSendThatNeverArrivedGivesBackThatTheStopWasOurs() {
        Room room = landedStopped().at(50, load(RoomEvent.By.RESTORE, DIRECT, false)).answered(51, null, false);

        assertThat(room.facts().ownStop()).isTrue();
    }

    @Test
    void theOwnLoadLandingKeepsTheDebtWholeItsPressAndItsWaitToo() {
        Room room = room().pressed(0, true).at(0, new RoomEvent.LoadSent(RoomEvent.By.PRESS, Rooms.KEY, RELAY,
            Loaded.RELAY, ALBUM, false, 0)).answered(0, Delivery.UNSURE, false);
        Restore.Owed before = room.owed();

        room.at(40, report(RELAY, Doing.STOPPED));

        assertThat(room.owed()).isEqualTo(before.landed(seconds(40)));
        assertThat(room.owed().by()).isEqualTo(RoomEvent.By.PRESS);
        assertThat(room.owed().due()).isEqualTo(before.due());
        assertThat(room.owed().cause()).isEqualTo(before.cause());
    }

    @Test
    void anotherLoadsLandingIsNewAndBringsBackWhatWasLoadedLast() {
        Room room = room().at(0, load(RoomEvent.By.MOVE, RELAY, false)).answered(0, Delivery.UNSURE, false)
            .at(5, new RoomEvent.LoadSent(RoomEvent.By.PRESS, "second", DIRECT, Loaded.DIRECT, RELAY, false, 0))
            .answered(5, Delivery.ANSWERED, false).at(40, report(RELAY, Doing.STOPPED));

        assertThat(room.owed().key()).isEqualTo("second");
        assertThat(room.owed().address()).isEqualTo(RELAY);
        assertThat(room.owed().madeAt()).isEqualTo(seconds(40));
        assertThat(room.owed().tries()).isZero();
    }

    @Test
    void anAddressSeenPlayingThereIsUsedUpEvenWhileItsCallIsOut() {
        Room seen = room().at(0, load(RoomEvent.By.MOVE, RELAY, false)).at(1, report(RELAY, Doing.PLAYING))
            .answered(2, Delivery.UNSURE, false);
        Room answered = room().at(0, load(RoomEvent.By.MOVE, RELAY, false)).answered(0, Delivery.UNSURE, false)
            .at(1, load(RoomEvent.By.PRESS, RELAY, false)).answered(1, Delivery.ANSWERED, false);

        assertThat(seen.facts().unanswered()).isEmpty();
        assertThat(answered.facts().unanswered()).isEmpty();
    }

    @Test
    void theAddressAndKeyAreNotedEvenWhenTheDebtWasPaidBeforeTheAnswer() {
        Room room = pressed().at(6, load(RoomEvent.By.RESTORE, DIRECT, false));
        room.at(7, new RoomEvent.Left(Why.PAID, room.owed().number(), seconds(7)))
            .answered(8, Delivery.UNSURE, false);

        assertThat(room.facts().unanswered()).containsOnlyKeys(DIRECT);
        assertThat(room.facts().unanswered().get(DIRECT).key()).isEqualTo(KEY);
    }

    @Test
    void theHeirTakesTheDebtTheOlderAgeAndTheLaterIntent() {
        RoomFacts from = moved().pressed(3, false).facts();

        Room heir = room().inherits(10, from);

        assertThat(heir.owed()).isEqualTo(from.owed());
        assertThat(heir.facts().last()).isEqualTo(Last.SILENCE);
        Room own = room().pressed(20, true).inherits(21, from);
        assertThat(own.facts().last()).isEqualTo(Last.MUSIC);
        assertThat(own.owed()).isEqualTo(from.owed());
        Room same = restoreSent(loaded(RoomEvent.By.MOVE, RELAY, false), 4).inherits(10, from);
        assertThat(same.owed().tries()).isEqualTo(1);
        assertThat(same.owed().madeAt()).isZero();
    }

    @Test
    void theHeirGetsTheJudgementsAndTheRestoresWait() {
        RoomFacts from = restored().at(6, judged(Cause.LISTENER_LOST, 6)).facts();

        RoomFacts heir = room().inherits(10, from).facts();

        assertThat(heir.judged()).isEqualTo(from.judged());
        assertThat(heir.restoreUntil()).isEqualTo(from.restoreUntil());
    }

    @Test
    void aDebtLeftForSomethingChosenIsKeptTenSecondsForAnHeirOnly() {
        RoomFacts left = moved().left(9, Why.CHOSEN_ELSE, 9).facts();

        assertThat(left.owed()).isNull();
        assertThat(room().inherits(19, left).owed()).isNotNull();
        assertThat(room().inherits(20, left).owed()).isNull();
        assertThat(moved().left(9, Why.PAID, 9).facts().kept()).isNull();
    }

    @Test
    void aRoomThatJoinsAGroupTakesOverItsRecordAndItsOwnEnds() {
        RoomFacts group = moved().facts();

        RoomFacts joined = room().refused(5, false).facts().joining(group, new Mark(99, seconds(10)));

        assertThat(joined.last()).isEqualTo(group.last());
        assertThat(joined.owed()).isNull();
        assertThat(joined.leads()).isFalse();
    }

    @Test
    void onlyAQuickStopIsUndoneByARestoreGoing() {
        Room paused = pressed().at(2, report(RELAY, Doing.TRANSITIONING)).at(3, report(RELAY, Doing.STOPPED))
            .refused(4, false).restoring(5);

        assertThat(paused.facts().last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void aRestoreToldOfAnotherDebtChangesNothing() {
        Room room = moved();
        RoomFacts before = room.facts();

        room.at(9, new RoomEvent.Restoring(room.owed().number() + 1));

        assertThat(room.facts().before()).isEqualTo(before.before());
        assertThat(room.restoring(10).facts().before().load()).isZero();
    }

    @Test
    void endingADebtWritesDownOnlyWhatItShould() {
        assertThat(moved().left(9, Why.PAID, 9).owed()).isNull();
        assertThat(moved().left(9, Why.STOPPED_BY_PERSON, 9).facts().last()).isEqualTo(Last.SILENCE);
        assertThat(moved().pressed(9, true).left(9, Why.PAUSED, 8).facts().last()).isEqualTo(Last.MUSIC);
        assertThat(moved().left(9, Why.CHOSEN_ELSE, 9).facts().last()).isEqualTo(Last.NONE);
        Room named = moved();
        assertThat(named.at(9, new RoomEvent.Left(Why.PAID, named.owed().number() + 1, seconds(9))).owed())
            .isNotNull();
    }
}
