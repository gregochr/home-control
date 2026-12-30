package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.ended;
import static org.gregochr.home.sonos.command.Rooms.joinedOnly;
import static org.gregochr.home.sonos.command.Rooms.judged;
import static org.gregochr.home.sonos.command.Rooms.listening;
import static org.gregochr.home.sonos.command.Rooms.load;
import static org.gregochr.home.sonos.command.Rooms.loaded;
import static org.gregochr.home.sonos.command.Rooms.nobody;
import static org.gregochr.home.sonos.command.Rooms.offline;
import static org.gregochr.home.sonos.command.Rooms.oldListener;
import static org.gregochr.home.sonos.command.Rooms.pressed;
import static org.gregochr.home.sonos.command.Rooms.read;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.room;
import static org.gregochr.home.sonos.command.Rooms.seconds;
import static org.gregochr.home.sonos.command.Rooms.seen;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Ended;
import org.gregochr.home.sonos.command.Restore.Evidence;
import org.gregochr.home.sonos.command.Restore.Leave;
import org.gregochr.home.sonos.command.Restore.Observation;
import org.gregochr.home.sonos.command.Restore.Send;
import org.gregochr.home.sonos.command.Restore.Shown;
import org.gregochr.home.sonos.command.Restore.Wait;
import org.gregochr.home.sonos.command.Restore.Why;
import org.gregochr.home.sonos.command.Rooms.Room;
import org.junit.jupiter.api.Test;

/** Every row of the decision, in its order, and both sides of each of its conditions. */
class RestoreTest {

    private static final Observation STOPPED_ON_RELAY = seen(RELAY, Doing.STOPPED);
    private static final Observation FOLLOWING = seen("x-rincon:192.0.2.1", Doing.PLAYING);

    private static Restore.Decision leave(Why why) {
        return new Leave(why);
    }

    private static Restore.Decision until(long second) {
        return new Wait(seconds(second));
    }

    /** A move of a silent room, answered at 0 s: due at 5 s. */
    private static Room moved() {
        return loaded(RoomEvent.By.MOVE, RELAY, false);
    }

    private static Room unsure(RoomEvent.By by, boolean playing) {
        return room().at(0, load(by, RELAY, playing)).answered(0, Delivery.UNSURE, false);
    }

    @Test
    void rowOneNothingOwed() {
        assertThat(room().decide(0, STOPPED_ON_RELAY, nobody())).isEqualTo(leave(Why.NOTHING_OWED));
    }

    @Test
    void rowTwoTenMinutesFromWhenItWasMade() {
        assertThat(moved().decide(599, STOPPED_ON_RELAY, nobody())).isEqualTo(new Send());
        assertThat(moved().decide(600, STOPPED_ON_RELAY, nobody())).isEqualTo(leave(Why.EXPIRED));
    }

    @Test
    void noWaitGoesPastTheDebtsOwnEnd() {
        Room room = moved().at(599, new RoomEvent.Waiting(true));

        assertThat(room.decide(599, STOPPED_ON_RELAY, nobody())).isEqualTo(until(600));
        assertThat(room.decide(598, STOPPED_ON_RELAY, nobody())).isEqualTo(until(599));
    }

    @Test
    void rowThreeACommandStillToRunOrAStopBeingJudgedIsWaitedFor() {
        assertThat(moved().at(1, new RoomEvent.Waiting(true)).decide(9, STOPPED_ON_RELAY, nobody()))
            .isEqualTo(until(10));
        assertThat(moved().at(1, new RoomEvent.Judging(true)).decide(9, STOPPED_ON_RELAY, nobody()))
            .isEqualTo(until(10));
        assertThat(moved().at(1, new RoomEvent.Judging(true)).at(2, new RoomEvent.Closing(Rooms.KEY, null,
            Restore.Loaded.RELAY, Rooms.NOW)).decide(9, STOPPED_ON_RELAY, nobody())).isEqualTo(new Send());
    }

    @Test
    void rowFourASilenceThatReachedTheSpeakerEndsIt() {
        Room room = moved().pressed(20, false);

        assertThat(room.decide(21, STOPPED_ON_RELAY, nobody())).isEqualTo(leave(Why.SILENCED));
    }

    @Test
    void rowFiveASuspendedSilenceGoesWithTheFirstWordAfterASpell() {
        Room away = moved().at(10, offline(Doing.PLAYING)).refused(20, false);
        Room back = moved().at(10, offline(Doing.PLAYING)).refused(20, false)
            .at(30, report(RELAY, Doing.STOPPED)).at(30, read(RELAY, Doing.STOPPED));

        assertThat(back.decide(31, STOPPED_ON_RELAY, nobody())).isEqualTo(leave(Why.SILENCED));
        assertThat(away.at(21, new RoomEvent.Closing(Rooms.KEY, null, Restore.Loaded.RELAY, Rooms.NOW))
            .decide(22, STOPPED_ON_RELAY, nobody())).isEqualTo(leave(Why.SILENCED));
    }

    @Test
    void rowSixASpeakerNeverAwayLeavesTheDebtSuspended() {
        Room room = moved().refused(20, false).at(30, report(RELAY, Doing.STOPPED))
            .at(30, read(RELAY, Doing.STOPPED));

        assertThat(room.decide(31, STOPPED_ON_RELAY, nobody())).isEqualTo(until(36));
    }

    @Test
    void rowSevenAnotherRoomLeadsThisMusic() {
        assertThat(moved().at(1, new RoomEvent.Regrouped(false)).decide(2, STOPPED_ON_RELAY, nobody()))
            .isEqualTo(leave(Why.HANDED_ON));
    }

    @Test
    void rowSevenADebtIsNeverHandedToNobody() {
        Room member = moved().at(1, new RoomEvent.Regrouped(false));

        assertThat(member.decideWithNoHeir(2, STOPPED_ON_RELAY, nobody())).isEqualTo(until(3));
    }

    @Test
    void rowSevenAtShutdownWithNoHeirKnownTheReadDecides() {
        Room member = moved().at(1, new RoomEvent.Regrouped(false)).at(2,
            new RoomEvent.Closing(Rooms.KEY, null, Restore.Loaded.RELAY, Rooms.NOW));

        assertThat(member.decide(3, STOPPED_ON_RELAY, nobody())).isEqualTo(leave(Why.HANDED_ON));
        assertThat(member.decideWithNoHeir(3, FOLLOWING, nobody())).isEqualTo(leave(Why.CHOSEN_ELSE));
        assertThat(member.decideWithNoHeir(3, STOPPED_ON_RELAY, nobody())).isEqualTo(new Send());
    }

    @Test
    void rowEightAGroupJustChangedIsGivenTenSeconds() {
        Room room = moved().at(20, new RoomEvent.Regrouped(true));

        assertThat(room.decide(29, STOPPED_ON_RELAY, nobody())).isEqualTo(until(30));
        assertThat(room.decide(30, STOPPED_ON_RELAY, nobody())).isEqualTo(new Send());
    }

    @Test
    void rowNineMusicJustAskedWithNothingLoadedSinceIsGivenTenSeconds() {
        Room room = moved().refused(20, true);

        assertThat(room.decide(29, STOPPED_ON_RELAY, nobody())).isEqualTo(until(30));
        assertThat(room.decide(30, STOPPED_ON_RELAY, nobody())).isEqualTo(new Send());
    }

    @Test
    void rowTenASpeakerThatDoesNotAnswerIsAskedLessOften() {
        Room room = moved().at(10, Rooms.look(Observation.none()))
            .at(11, Rooms.look(Observation.none()));

        assertThat(room.decide(11, Observation.none(), nobody())).isEqualTo(until(21));
        assertThat(room.at(12, new RoomEvent.Closing(Rooms.KEY, null, Restore.Loaded.RELAY, Rooms.NOW))
            .decide(12, Observation.none(), nobody())).isEqualTo(leave(Why.UNREACHABLE));
    }

    @Test
    void rowElevenASpeakerThatFollowsIsGivenTenSecondsFromTheFirstReadSayingSo() {
        Observation follows = seen("x-rincon:192.0.2.1", Doing.PLAYING);
        Room room = moved().at(20, Rooms.look(follows))
            .at(25, Rooms.look(follows));

        assertThat(room.decide(29, follows, nobody())).isEqualTo(until(30));
        assertThat(room.decide(30, follows, nobody())).isEqualTo(leave(Why.CHOSEN_ELSE));
        assertThat(moved().decide(20, follows, nobody())).isEqualTo(until(30));
    }

    @Test
    void rowsTwelveAndFourteenAnEmptySpeakerIsSentToOnlyAfterASpell() {
        Observation empty = seen("", Doing.STOPPED);
        Room back = moved().at(1, offline(Doing.PLAYING)).at(20, report("", Doing.STOPPED));
        Room played = moved().at(1, offline(Doing.PLAYING)).at(20, report(ALBUM + "2", Doing.PLAYING));

        assertThat(back.decide(30, empty, nobody())).isEqualTo(new Send());
        assertThat(played.decide(30, empty, nobody())).isEqualTo(leave(Why.CHOSEN_ELSE));
        assertThat(moved().decide(30, empty, nobody())).isEqualTo(leave(Why.CHOSEN_ELSE));
        assertThat(back.decide(30, seen("", Doing.PLAYING), nobody())).isEqualTo(leave(Why.CHOSEN_ELSE));
    }

    @Test
    void rowThirteenAnEmptySpeakerAsItWasBeforeAnUnsureLoadIsSentTo() {
        Room room = room().at(0, new RoomEvent.LoadSent(RoomEvent.By.MOVE, Rooms.KEY, RELAY, Restore.Loaded.RELAY, "",
            false, RoomFacts.NEVER)).answered(0, Delivery.UNSURE, false);

        assertThat(room.decide(30, seen("", Doing.STOPPED), nobody())).isEqualTo(new Send());
    }

    @Test
    void rowFifteenAsItWasAndPlayingIsLeftAsleep() {
        Room room = unsure(RoomEvent.By.PRESS, false);

        assertThat(room.decide(30, seen(ALBUM, Doing.PLAYING), nobody())).isEqualTo(until(90));
        assertThat(room.decide(30, seen(ALBUM, Doing.TRANSITIONING), nobody())).isEqualTo(until(90));
        assertThat(room.at(31, new RoomEvent.Closing(Rooms.KEY, null, Restore.Loaded.RELAY, Rooms.NOW))
            .decide(31, seen(ALBUM, Doing.PLAYING), nobody())).isEqualTo(leave(Why.CHOSEN_ELSE));
    }

    @Test
    void rowSixteenAStopOrPauseOfWhatPlayedThereIsAPersons() {
        Room playing = unsure(RoomEvent.By.MOVE, true);
        Room seenPlaying = unsure(RoomEvent.By.MOVE, false).at(10, read(ALBUM, Doing.PLAYING));

        assertThat(playing.decide(30, seen(ALBUM, Doing.STOPPED), nobody())).isEqualTo(leave(Why.STOPPED_BY_PERSON));
        assertThat(playing.decide(30, seen(ALBUM, Doing.PAUSED), nobody())).isEqualTo(leave(Why.PAUSED));
        assertThat(seenPlaying.decide(30, seen(ALBUM, Doing.STOPPED), nobody()))
            .isEqualTo(leave(Why.STOPPED_BY_PERSON));
    }

    @Test
    void rowSixteenAfterASpellNeedsItToHaveBeenSeenPlayingThereSince() {
        Room away = unsure(RoomEvent.By.MOVE, true).at(10, offline(Doing.PLAYING)).at(20, read(ALBUM, Doing.STOPPED));
        Room back = unsure(RoomEvent.By.MOVE, true).at(10, offline(Doing.PLAYING)).at(20, read(ALBUM, Doing.PLAYING));

        assertThat(away.decide(40, seen(ALBUM, Doing.STOPPED), nobody())).isEqualTo(new Send());
        assertThat(back.decide(40, seen(ALBUM, Doing.STOPPED), nobody())).isEqualTo(leave(Why.STOPPED_BY_PERSON));
    }

    @Test
    void rowSixteenIsNotUndoneByMusicPressedBeforeItWasLastSeenMoving() {
        Room before = unsure(RoomEvent.By.MOVE, true).pressed(15, true).at(20, read(ALBUM, Doing.PLAYING));
        Room after = unsure(RoomEvent.By.MOVE, true).at(20, read(ALBUM, Doing.PLAYING)).pressed(25, true);

        assertThat(before.decide(40, seen(ALBUM, Doing.STOPPED), nobody()))
            .isEqualTo(leave(Why.STOPPED_BY_PERSON));
        assertThat(after.decide(40, seen(ALBUM, Doing.STOPPED), nobody())).isEqualTo(new Send());
    }

    /** quickStop is a load's own: a debt out of reach is judged by its own row. */
    @Test
    void rowSixteenGivesNoSecondGoToAStopOfADebtOutOfReach() {
        Room room = unsure(RoomEvent.By.PRESS, true).at(10, offline(Doing.PLAYING)).pressed(15, true)
            .at(20, read(ALBUM, Doing.TRANSITIONING)).at(25, read(ALBUM, Doing.STOPPED));

        assertThat(room.facts().quickStop()).isTrue();
        assertThat(room.decide(40, seen(ALBUM, Doing.STOPPED), nobody())).isEqualTo(leave(Why.STOPPED_BY_PERSON));
    }

    @Test
    void rowSeventeenAsItWasAndNeverPlayingIsSentTo() {
        Room room = unsure(RoomEvent.By.MOVE, false);

        assertThat(room.decide(30, seen(ALBUM, Doing.STOPPED), nobody())).isEqualTo(new Send());
        assertThat(room.decide(30, seen(ALBUM, Doing.PAUSED), nobody())).isEqualTo(new Send());
    }

    @Test
    void rowEighteenSomethingElseChosenEndsIt() {
        assertThat(moved().decide(30, seen(ALBUM, Doing.STOPPED), nobody())).isEqualTo(leave(Why.CHOSEN_ELSE));
        assertThat(moved().decide(30, seen("other", Doing.STOPPED), nobody())).isEqualTo(leave(Why.CHOSEN_ELSE));
        assertThat(moved().decide(30, seen(DIRECT, Doing.STOPPED), nobody())).isEqualTo(leave(Why.CHOSEN_ELSE));
        assertThat(unsure(RoomEvent.By.MOVE, false).decide(30, seen(DIRECT, Doing.STOPPED), nobody()))
            .isEqualTo(new Send());
    }

    @Test
    void rowNineteenSoundOnOurAddressPaysButNotAsShutdownHandsBack() {
        assertThat(moved().decide(30, seen(RELAY, Doing.PLAYING), listening())).isEqualTo(leave(Why.PAID));
        assertThat(loaded(RoomEvent.By.MOVE, DIRECT, false).decide(30, seen(DIRECT, Doing.PLAYING), nobody()))
            .isEqualTo(leave(Why.PAID));
        assertThat(moved().at(20, new RoomEvent.Closing(Rooms.KEY, RELAY, Restore.Loaded.RELAY, Rooms.NOW))
            .decide(30, seen(RELAY, Doing.PLAYING), listening())).isEqualTo(new Send());
    }

    @Test
    void rowTwentyAPauseNotKnownFromBeforeThePressIsAPersons() {
        Room before = room().at(0, report(RELAY, Doing.PAUSED)).pressed(5, true)
            .at(5, load(RoomEvent.By.PRESS, RELAY, false)).answered(5, Delivery.ANSWERED, false);

        assertThat(pressed().decide(30, seen(RELAY, Doing.PAUSED), nobody())).isEqualTo(leave(Why.PAUSED));
        assertThat(before.decide(30, seen(RELAY, Doing.PAUSED), nobody())).isEqualTo(new Send());
    }

    /** Reads the stop as the shell does, telling it first, and asks. */
    private static Restore.Decision found(Room room, long second, Evidence heard) {
        return room.reads(second, RELAY, Doing.STOPPED, heard).decide(second, STOPPED_ON_RELAY, heard);
    }

    private static Room opening(Room room) {
        return room.at(1, report(RELAY, Doing.TRANSITIONING));
    }

    @Test
    void aStopThatIsAPersonsIsSilenceByTheLastIntent() {
        assertThat(found(opening(loaded(RoomEvent.By.MOVE, RELAY, true)), 30, listening()))
            .isEqualTo(leave(Why.SILENCED));
        assertThat(found(opening(loaded(RoomEvent.By.MOVE, RELAY, true)), 30, nobody())).isEqualTo(new Send());
        assertThat(found(opening(moved()), 30, listening())).isEqualTo(leave(Why.SILENCED));
    }

    @Test
    void aStopFoundWhereNothingWasSeenMovingIsNoStop() {
        assertThat(found(loaded(RoomEvent.By.MOVE, RELAY, true), 30, listening())).isEqualTo(new Send());
    }

    @Test
    void aPressLoadsStopIsUndoneOnceWithinThirtySeconds() {
        assertThat(found(opening(pressed()), 30, nobody())).isEqualTo(new Send());
        assertThat(found(opening(pressed()), 31, nobody())).isEqualTo(leave(Why.SILENCED));
        Room used = opening(pressed()).reads(10, RELAY, Doing.STOPPED, nobody()).restoring(10);
        used.at(11, report(DIRECT, Doing.TRANSITIONING));
        assertThat(found(used, 12, nobody())).isEqualTo(leave(Why.SILENCED));
    }

    @Test
    void theDebtsOwnPressIsNotCountedAsOneSinceTheMusicWasHeard() {
        assertThat(found(opening(pressed()).at(40, judged(Cause.LISTENER_LOST, 40)), 41, ended(Ended.BY_SPEAKER)))
            .isEqualTo(leave(Why.SILENCED));
        assertThat(found(opening(pressed()).at(40, judged(Cause.LISTENER_LOST, 40)), 41, ended(Ended.STUCK)))
            .isEqualTo(new Send());
        Room pressedSince = opening(pressed()).at(40, judged(Cause.LISTENER_LOST, 40)).refused(45, true);
        assertThat(found(pressedSince, 56, ended(Ended.BY_SPEAKER))).isEqualTo(new Send());
    }

    @Test
    void aPressBeforeAMoveThatWasNeverHeardMakesAStopOlderThanIt() {
        Room room = room().pressed(0, true).at(1, load(RoomEvent.By.MOVE, RELAY, true));

        assertThat(room.decide(30, STOPPED_ON_RELAY, listening())).isEqualTo(new Send());
    }

    @Test
    void afterAnAnsweredRestoreAStopReadIsJudgedByTheLoadNotTheCause() {
        Room lost = room().at(0, judged(Cause.LISTENER_LOST, 0)).at(1, load(RoomEvent.By.RESTORE, DIRECT, false))
            .answered(1, Delivery.ANSWERED, false);

        assertThat(lost.decide(30, seen(DIRECT, Doing.STOPPED), ended(Ended.BY_SPEAKER))).isEqualTo(new Send());
    }

    @Test
    void aPressSinceTheMusicWasHeardKeepsWhatPlayedThereFromBeingAPersonsStop() {
        Room room = unsure(RoomEvent.By.MOVE, true).refused(2, true);

        assertThat(room.decide(30, seen(ALBUM, Doing.STOPPED), nobody())).isEqualTo(new Send());
    }

    @Test
    void theDebtsOwnPressSupersedesAnEarlierOneNeverHeard() {
        Room room = room().pressed(0, true).pressed(2, true).at(2, new RoomEvent.LoadSent(RoomEvent.By.PRESS,
            Rooms.KEY, RELAY, Restore.Loaded.RELAY, ALBUM, false, seconds(2))).answered(2, Delivery.ANSWERED, false);

        assertThat(found(opening(room), 40, nobody())).isEqualTo(leave(Why.SILENCED));
    }

    @Test
    void aStopInTheSpellOfARoomOutOfReachIsNotAPersons() {
        Room room = moved().at(1, offline(Doing.TRANSITIONING)).at(20, report(RELAY, Doing.STOPPED))
            .at(20, read(RELAY, Doing.STOPPED));

        assertThat(room.decide(30, STOPPED_ON_RELAY, listening())).isEqualTo(new Send());
    }

    @Test
    void anOutOfReachRoomOnTheStationsOwnAddressIsOwedToo() {
        Room room = room()
            .at(1, new RoomEvent.Offline(Rooms.KEY, DIRECT, Restore.Loaded.DIRECT, Doing.PLAYING, Rooms.NOW))
            .at(20, report(DIRECT, Doing.STOPPED));

        assertThat(room.decide(30, seen(DIRECT, Doing.STOPPED), nobody())).isEqualTo(new Send());
    }

    @Test
    void rowTwentyTwoTheWaitAndWhatGivesItLonger() {
        assertThat(moved().decide(4, STOPPED_ON_RELAY, nobody())).isEqualTo(until(5));
        assertThat(moved().decide(5, STOPPED_ON_RELAY, nobody())).isEqualTo(new Send());
        assertThat(moved().decide(9, STOPPED_ON_RELAY, joinedOnly())).isEqualTo(until(10));
        assertThat(moved().decide(10, STOPPED_ON_RELAY, joinedOnly())).isEqualTo(new Send());
        Room direct = loaded(RoomEvent.By.MOVE, DIRECT, false);
        assertThat(direct.decide(29, seen(DIRECT, Doing.TRANSITIONING), nobody())).isEqualTo(until(30));
        assertThat(direct.decide(10, seen(DIRECT, Doing.STOPPED), nobody())).isEqualTo(new Send());
    }

    @Test
    void rowTwentyThreeFiveTriesAndNoMore() {
        Room room = moved();
        for (int restore = 0; restore < 5; restore++) {
            room.at(restore + 1, load(RoomEvent.By.RESTORE, DIRECT, false))
                .answered(restore + 1, Delivery.ANSWERED, false);
        }

        assertThat(room.decide(300, seen(DIRECT, Doing.STOPPED), nobody())).isEqualTo(leave(Why.GAVE_UP));
        assertThat(room.at(301, new RoomEvent.Closing(Rooms.KEY, null, Restore.Loaded.RELAY, Rooms.NOW))
            .decide(301, seen(DIRECT, Doing.STOPPED), nobody())).isEqualTo(new Send());
    }

    @Test
    void rowTwentyFourShutdownDoesNotWait() {
        Room room = moved().at(1, new RoomEvent.Closing(Rooms.KEY, null, Restore.Loaded.RELAY, Rooms.NOW));

        assertThat(room.decide(1, STOPPED_ON_RELAY, nobody())).isEqualTo(new Send());
        assertThat(room.decide(1, seen(RELAY, Doing.TRANSITIONING), nobody())).isEqualTo(new Send());
    }

    @Test
    void theWaitsAfterEachRestoreAndForASilentSpeaker() {
        assertThat(java.util.stream.IntStream.range(0, 7).mapToObj(tries -> Restore.waitAfter(tries).toSeconds()))
            .containsExactly(10L, 20L, 40L, 80L, 160L, 200L, 200L);
        assertThat(java.util.stream.IntStream.range(0, 7).mapToObj(missed -> Restore.silentWait(missed).toSeconds()))
            .containsExactly(5L, 5L, 10L, 20L, 40L, 60L, 60L);
    }

    @Test
    void whatTheAddressShownIs() {
        Restore.Owed owed = moved().owed();

        assertThat(Restore.shown(Observation.none(), owed)).isEqualTo(Shown.UNREADABLE);
        assertThat(Restore.shown(seen(RELAY, Doing.STOPPED), owed)).isEqualTo(Shown.OWED_RELAY);
        assertThat(Restore.shown(seen(DIRECT, Doing.STOPPED), owed)).isEqualTo(Shown.OWN_DIRECT);
        assertThat(Restore.shown(seen("x-rincon:192.0.2.1", Doing.STOPPED), owed)).isEqualTo(Shown.FOLLOWS);
        assertThat(Restore.shown(seen("", Doing.STOPPED), owed)).isEqualTo(Shown.EMPTY);
        assertThat(Restore.shown(seen(ALBUM, Doing.STOPPED), owed)).isEqualTo(Shown.REPLACED);
        assertThat(Restore.shown(seen("other", Doing.STOPPED), owed)).isEqualTo(Shown.OTHER);
    }

    @Test
    void wasThereNeedsAnUnsureLoadAndNeverMeansTheRelaysAddress() {
        Restore.Owed unsure = unsure(RoomEvent.By.MOVE, false).owed();
        Restore.Owed unknown = room().at(0, new RoomEvent.LoadSent(RoomEvent.By.MOVE, Rooms.KEY, RELAY,
            Restore.Loaded.RELAY, null, false, RoomFacts.NEVER)).owed();

        assertThat(Restore.wasThere(seen(ALBUM, Doing.STOPPED), unsure)).isTrue();
        assertThat(Restore.wasThere(seen("other", Doing.STOPPED), unsure)).isFalse();
        assertThat(Restore.wasThere(seen(ALBUM, Doing.STOPPED), moved().owed())).isFalse();
        assertThat(Restore.wasThere(seen(RELAY, Doing.STOPPED), unsure)).isFalse();
        assertThat(Restore.wasThere(Observation.none(), unsure)).isFalse();
        assertThat(Restore.wasThere(seen("other", Doing.STOPPED), unknown)).isTrue();
        assertThat(Restore.wasThere(seen(DIRECT, Doing.STOPPED), unknown)).isFalse();
    }

    @Test
    void whatSoundsForEachCause() {
        Observation relay = seen(RELAY, Doing.PLAYING);
        Restore.Owed load = moved().owed();
        Restore.Owed press = room().at(0, Rooms.plainPlay(RELAY)).owed();
        Restore.Owed station = room().at(0, judged(Cause.STATION_FAILED, 0)).owed();
        Restore.Owed lost = room().at(0, judged(Cause.LISTENER_LOST, 0)).owed();
        Restore.Owed away = room().at(0, offline(Doing.PLAYING)).owed();
        Restore.Owed left = room().at(0, judged(Cause.LEFT_OVER, 0)).owed();
        long early = seconds(1);
        long late = seconds(5);

        assertThat(sound(load, seen(RELAY, Doing.TRANSITIONING), listening(), late)).isFalse();
        assertThat(sound(load, relay, listening(), early)).isTrue();
        assertThat(sound(load, relay, oldListener(), early)).isFalse();
        assertThat(sound(load, relay, oldListener(), late)).isTrue();
        assertThat(sound(load, relay, joinedOnly(), late)).isFalse();
        assertThat(sound(load, seen(DIRECT, Doing.PLAYING), nobody(), early)).isTrue();
        assertThat(sound(press, relay, oldListener(), late)).isTrue();
        assertThat(sound(station, relay, listening(), late)).isTrue();
        assertThat(sound(station, relay, oldListener(), late)).isFalse();
        assertThat(sound(lost, relay, oldListener(), early)).isTrue();
        assertThat(sound(lost, relay, nobody(), early)).isFalse();
        assertThat(sound(away, relay, oldListener(), early)).isTrue();
        assertThat(sound(away, relay, nobody(), early)).isFalse();
        assertThat(sound(left, relay, listening(), late)).isFalse();
    }

    private static boolean sound(Restore.Owed owed, Observation seen, Restore.Evidence heard, long now) {
        return Restore.sound(owed, seen, Rooms.from(owed, heard), now);
    }
}
