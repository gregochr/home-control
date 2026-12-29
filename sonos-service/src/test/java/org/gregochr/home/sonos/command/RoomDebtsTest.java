package org.gregochr.home.sonos.command;

import static org.gregochr.home.sonos.command.Rooms.nobody;
import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.judged;
import static org.gregochr.home.sonos.command.Rooms.listening;
import static org.gregochr.home.sonos.command.Rooms.load;
import static org.gregochr.home.sonos.command.Rooms.loaded;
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

    /**
     * A restore is answered and the speaker is then found stopped on what it loaded. Seen opening since the answer,
     * that stop is someone's: silence, and nothing more is sent. Never seen moving, it is the load not starting.
     */
    @Test
    void aStopAfterARestoreSeenOpeningIsSilenceAndOneNeverSeenMovingIsNot() {
        Room opened = restored().reads(6, DIRECT, Doing.TRANSITIONING, nobody())
            .reads(7, DIRECT, Doing.STOPPED, nobody());
        Room never = restored().reads(7, DIRECT, Doing.STOPPED, nobody());

        assertThat(opened.facts().last()).isEqualTo(Last.SILENCE);
        assertThat(opened.decide(300, seen(DIRECT, Doing.STOPPED), nobody())).isInstanceOf(Restore.Leave.class);
        assertThat(never.facts().last()).isEqualTo(Last.NONE);
        assertThat(never.decide(300, seen(DIRECT, Doing.STOPPED), nobody())).isInstanceOf(Restore.Send.class);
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
    void anAnswerForAnotherLoadOrASecondOneChangesNothing() {
        Room room = restored();
        long first = room.load();
        restoreSent(room, 30);
        RoomFacts sent = room.facts();

        room.at(31, new RoomEvent.Answered(first, Delivery.ANSWERED, false));

        assertThat(room.owed()).isEqualTo(sent.owed());
        room.answered(32, Delivery.ANSWERED, false);
        Restore.Owed answered = room.owed();
        room.answered(33, Delivery.UNSURE, false);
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
            .at(40, read(RELAY, Doing.STOPPED)).owed().from()).isEqualTo(seconds(40));
    }

    private static Room landedStopped() {
        return room().pressed(0, true).at(0, new RoomEvent.LoadSent(RoomEvent.By.PRESS, Rooms.KEY, RELAY,
            Loaded.RELAY, ALBUM, false, 0)).answered(0, Delivery.UNSURE, false).at(40, report(RELAY, Doing.STOPPED));
    }

    @Test
    void aLandedStopStaysOursAtLaterReads() {
        Room room = landedStopped().at(50, report(RELAY, Doing.STOPPED)).at(60, read(RELAY, Doing.STOPPED));

        assertThat(room.facts().last()).isEqualTo(RoomFacts.Last.MUSIC);
    }

    @Test
    void aLandedStopThenPlayedAndStoppedInTheAppIsSilence() {
        Room room = landedStopped().at(100, report(RELAY, Doing.PLAYING)).at(110, report(RELAY, Doing.STOPPED));

        assertThat(room.facts().last()).isEqualTo(RoomFacts.Last.SILENCE);
    }

    @Test
    void theStopOfOurLoadUnderWayIsOurs() {
        Room stopped = loaded(RoomEvent.By.PRESS, RELAY, false);
        stopped.at(1, load(RoomEvent.By.PRESS, RELAY, false)).at(2, report(RELAY, Doing.STOPPED));
        assertThat(stopped.facts().last()).isEqualTo(RoomFacts.Last.MUSIC);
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
            .answered(5, Delivery.ANSWERED, false).at(40, read(RELAY, Doing.STOPPED));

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
        room.at(7, RoomEvent.Left.of(Why.PAID, room.owed(), seconds(7)))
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

        RoomFacts joined = room().refused(5, false).facts().joining("1", group, new Mark(99, seconds(10)));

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
    void endingADebtWritesDownOnlyWhatItShould() {
        assertThat(moved().left(9, Why.PAID, 9).owed()).isNull();
        assertThat(moved().left(9, Why.STOPPED_BY_PERSON, 9).facts().last()).isEqualTo(Last.SILENCE);
        assertThat(moved().pressed(9, true).left(9, Why.PAUSED, 8).facts().last()).isEqualTo(Last.MUSIC);
        assertThat(moved().left(9, Why.CHOSEN_ELSE, 9).facts().last()).isEqualTo(Last.NONE);
    }

    @Test
    void whatTheRelayFindsDuringASpellChangesNeitherCauseNorFrom() {
        for (Cause found : List.of(Cause.STATION_FAILED, Cause.LISTENER_LOST)) {
            Room before = moved().at(1, offline(Doing.PLAYING)).at(10, judged(found, 10));
            assertThat(before.owed().cause()).isEqualTo(Cause.OUT_OF_REACH);
            assertThat(before.owed().from()).isEqualTo(seconds(1));

            Room after = moved().at(1, offline(Doing.PLAYING)).at(20, report(RELAY, Doing.STOPPED))
                .at(20, read(RELAY, Doing.STOPPED)).at(30, judged(found, 30));
            assertThat(after.owed().cause()).isEqualTo(Cause.OUT_OF_REACH);
            assertThat(after.owed().from()).isEqualTo(seconds(20));
        }
    }

    @Test
    void aSpellAfterALostListenerIsOutOfReach() {
        Room room = moved().at(1, judged(Cause.LISTENER_LOST, 1)).at(2, offline(Doing.PLAYING));

        assertThat(room.owed().cause()).isEqualTo(Cause.OUT_OF_REACH);
        assertThat(room.owed().from()).isEqualTo(seconds(2));
    }

    @Test
    void onceARestoreIsAnsweredOrTheRoomHasSoundedTheStationsFailureCounts() {
        Room restored = restoreSent(moved().at(1, offline(Doing.PLAYING)), 5).answered(5, Delivery.ANSWERED, false)
            .at(30, judged(Cause.STATION_FAILED, 30));
        assertThat(restored.owed().cause()).isEqualTo(Cause.STATION_FAILED);

        Room refused = restoreSent(moved().at(1, offline(Doing.PLAYING)), 5).answered(5, Delivery.ANSWERED, true)
            .at(30, judged(Cause.STATION_FAILED, 30));
        assertThat(refused.owed().cause()).isEqualTo(Cause.OUT_OF_REACH);

        // The first word is where an out of reach debt counts from, so the sound is what is heard after it.
        Room sounded = moved().at(1, offline(Doing.PLAYING)).reports(20, RELAY, Doing.PLAYING, listening())
            .reports(21, RELAY, Doing.PLAYING, listening()).at(30, judged(Cause.STATION_FAILED, 30));
        assertThat(sounded.owed() == null ? null : sounded.owed().cause()).isEqualTo(Cause.STATION_FAILED);
    }

    private static RoomEvent restoreOf(long readAt) {
        return new RoomEvent.LoadSent(RoomEvent.By.RESTORE, KEY, DIRECT, Loaded.DIRECT, ALBUM, false,
            RoomFacts.NEVER, seconds(readAt));
    }

    @Test
    void aDecisionAppliesToTheDebtAsItWasWhenItsReadBegan() {
        Room room = moved().at(10, judged(Cause.STATION_FAILED, 10));

        assertThat(room.at(11, RoomEvent.Left.of(Why.GAVE_UP, room.owed(), seconds(9))).owed()).isNotNull();
        assertThat(room.at(13, RoomEvent.Left.of(Why.GAVE_UP, room.owed(), seconds(10))).owed()).isNull();
    }

    @Test
    void aRestoreCountsAgainstItsOwnDebtOnlyAndNeverMakesOne() {
        Room renewed = moved().at(10, judged(Cause.STATION_FAILED, 10));
        Restore.Owed owed = renewed.owed();

        assertThat(renewed.at(11, restoreOf(9)).owed()).isEqualTo(owed);
        assertThat(renewed.facts().loads()).hasSize(1);
        assertThat(renewed.at(13, restoreOf(10)).owed().tries()).isEqualTo(1);
        assertThat(room().at(1, restoreOf(1)).owed()).isNull();
        assertThat(room().at(1, restoreOf(1)).facts().loads()).hasSize(1);
    }

    @Test
    void aLeaveIsOfTheDebtOfItsNumberCauseFromAndTriesAndNoOther() {
        Room room = moved().at(10, judged(Cause.STATION_FAILED, 10));
        Restore.Owed owed = room.owed();
        List<RoomEvent.Left> others = List.of(
            new RoomEvent.Left(Why.GAVE_UP, owed.number() + 1, owed.cause(), owed.from(), owed.tries(), seconds(10)),
            new RoomEvent.Left(Why.GAVE_UP, owed.number(), Cause.LOADED, owed.from(), owed.tries(), seconds(10)),
            new RoomEvent.Left(Why.GAVE_UP, owed.number(), owed.cause(), owed.from() + 1, owed.tries(), seconds(10)),
            new RoomEvent.Left(Why.GAVE_UP, owed.number(), owed.cause(), owed.from(), owed.tries() + 1,
                seconds(10)));

        for (RoomEvent.Left other : others) {
            assertThat(room.copy().at(11, other).owed()).as("%s", other).isNotNull();
        }
    }
}
