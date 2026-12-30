package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.nobody;
import static org.gregochr.home.sonos.command.Rooms.offline;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.seconds;
import static org.gregochr.home.sonos.command.Rooms.seen;

import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** What a report naming the address our load replaced still says (version 3, section 3 (a)). */
class ReplacedAddressTest {

    private final Rooms.Room room = Rooms.room();

    private RoomFacts facts() {
        return room.facts();
    }

    private void tell(long second, RoomEvent event) {
        room.at(second, event);
    }

    /** A load over the relay's address, to the station's own. */
    private void loadOver(long second, RoomEvent.By by) {
        tell(second, new RoomEvent.LoadSent(by, KEY, DIRECT, Loaded.DIRECT, RELAY, true,
            by == RoomEvent.By.PRESS ? seconds(second) : RoomFacts.NEVER));
    }

    private void old(long second, Doing doing) {
        tell(second, report(RELAY, doing));
    }

    /** Heard playing, then loaded over by a restore at 20 s. */
    private void playedThenLoadedOver() {
        tell(1, report(RELAY, Doing.PLAYING));
        loadOver(20, RoomEvent.By.MOVE);
    }

    @Test
    void aPauseThereIsAPersonsAndDatedJustBeforeTheLoadThatReplacedIt() {
        playedThenLoadedOver();

        old(30, Doing.PAUSED);

        assertThat(facts().last()).isEqualTo(Last.SILENCE);
        assertThat(facts().silencedAt()).isEqualTo(seconds(20) - 1);
        assertThat(facts().reached()).isTrue();
    }

    @Test
    void itIsDatedByTheFirstLoadThatReplacedIt() {
        playedThenLoadedOver();
        loadOver(25, RoomEvent.By.MOVE);

        old(30, Doing.PAUSED);

        assertThat(facts().silencedAt()).isEqualTo(seconds(20) - 1);
    }

    @ParameterizedTest
    @EnumSource(value = Doing.class, names = "PAUSED", mode = EnumSource.Mode.EXCLUDE)
    void nothingElseThereSaysAnythingOfWhatIsWanted(Doing doing) {
        playedThenLoadedOver();

        old(30, doing);

        assertThat(facts().last()).isEqualTo(Last.NONE);
        assertThat(facts().said()).isEqualTo(Doing.PLAYING);
    }

    @Test
    void neitherDoesAPauseWhereTheRoomWasNeverSeenMoving() {
        tell(1, report(RELAY, Doing.STOPPED));
        loadOver(20, RoomEvent.By.MOVE);

        old(30, Doing.PAUSED);

        assertThat(facts().last()).isEqualTo(Last.NONE);
    }

    @Test
    void aPlayToldThereShowsThatItMovedButNotWhen() {
        tell(1, report(RELAY, Doing.STOPPED));
        loadOver(20, RoomEvent.By.MOVE);

        old(30, Doing.PLAYING);
        old(31, Doing.PAUSED);

        assertThat(facts().last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void aMusicPressSinceItWasSeenMovingStands() {
        tell(1, report(RELAY, Doing.PLAYING));
        tell(5, new RoomEvent.Press(true, false, false));
        loadOver(20, RoomEvent.By.MOVE);

        old(30, Doing.PLAYING);
        old(31, Doing.PAUSED);

        assertThat(facts().last()).isEqualTo(Last.MUSIC);
    }

    @Test
    void aMusicPressBeforeItWasSeenMovingDoesNot() {
        tell(0, new RoomEvent.Press(true, false, false));
        playedThenLoadedOver();

        old(30, Doing.PAUSED);

        assertThat(facts().last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void aNewSubscriptionsFirstReportIsAState() {
        playedThenLoadedOver();

        tell(30, new RoomEvent.Seen(seen(RELAY, Doing.PAUSED), nobody(), RoomEvent.From.REPORT, seconds(10)));

        assertThat(facts().last()).isEqualTo(Last.NONE);
    }

    @Test
    void movementBeforeOurOwnPauseCountsNoMore() {
        tell(1, report(RELAY, Doing.PLAYING));
        room.pressed(5, false);

        loadOver(20, RoomEvent.By.MOVE);

        assertThat(facts().news().moved()).isEqualTo(RoomFacts.NEVER);
    }

    @Test
    void norDoesMovementBeforeASpell() {
        playedThenLoadedOver();

        tell(25, offline(Doing.PLAYING));

        assertThat(facts().news().moved()).isEqualTo(RoomFacts.NEVER);
        old(30, Doing.PAUSED);
        assertThat(facts().last()).isEqualTo(Last.NONE);
    }

    @Test
    void movementSeenBeforeASpellIsNotTakenToALoadSentAfterIt() {
        tell(1, report(RELAY, Doing.PLAYING));
        tell(10, offline(Doing.PLAYING));

        loadOver(20, RoomEvent.By.MOVE);

        assertThat(facts().news().moved()).isEqualTo(RoomFacts.NEVER);
    }

    @Test
    void afterASpellItIsTheSpeakersFirstWordAndShowsThatItPlaysThere() {
        playedThenLoadedOver();
        tell(25, offline(Doing.PLAYING));

        old(100, Doing.PLAYING);

        assertThat(facts().awaitingWord()).isFalse();
        assertThat(facts().wordAt()).isEqualTo(seconds(100));
        assertThat(facts().unseenSinceSpell()).isFalse();
        assertThat(facts().playedThere()).isTrue();
    }

    /** Section 20: opening there is movement, so the stop after it is a person's. */
    @Test
    void openingThereAfterASpellCountsAsSeenThere() {
        playedThenLoadedOver();
        tell(25, offline(Doing.PLAYING));

        old(100, Doing.TRANSITIONING);

        assertThat(facts().unseenSinceSpell()).isFalse();
        assertThat(facts().playedThere()).isTrue();
    }

    @Test
    void soDoesOpeningThereThatAReadFinds() {
        playedThenLoadedOver();
        tell(25, offline(Doing.PLAYING));

        tell(100, new RoomEvent.Seen(seen(RELAY, Doing.TRANSITIONING), nobody(), RoomEvent.From.READ,
            RoomFacts.NEVER));

        assertThat(facts().playedThere()).isTrue();
    }

    @Test
    void openingThereWithNoSpellDoesNot() {
        playedThenLoadedOver();

        old(30, Doing.TRANSITIONING);
        tell(31, new RoomEvent.Seen(seen(RELAY, Doing.TRANSITIONING), nobody(), RoomEvent.From.READ,
            RoomFacts.NEVER));

        assertThat(facts().playedThere()).isFalse();
    }

    @Test
    void norDoesOpeningThereUnderALoadSentSinceTheSpell() {
        tell(1, report(RELAY, Doing.PLAYING));
        tell(10, offline(Doing.PLAYING));
        tell(15, report(RELAY, Doing.STOPPED));
        loadOver(20, RoomEvent.By.MOVE);

        tell(30, new RoomEvent.Seen(seen(RELAY, Doing.TRANSITIONING), nobody(), RoomEvent.From.READ,
            RoomFacts.NEVER));

        assertThat(facts().playedThere()).isFalse();
    }

    @Test
    void norDoesOpeningSomewhereElseAfterASpell() {
        playedThenLoadedOver();
        tell(25, offline(Doing.PLAYING));

        tell(100, new RoomEvent.Seen(seen(ALBUM, Doing.TRANSITIONING), nobody(), RoomEvent.From.READ,
            RoomFacts.NEVER));

        assertThat(facts().playedThere()).isFalse();
    }

    @Test
    void stoppedThereAfterASpellIsOnlyTheFirstWord() {
        playedThenLoadedOver();
        tell(25, offline(Doing.PLAYING));

        old(100, Doing.STOPPED);

        assertThat(facts().wordAt()).isEqualTo(seconds(100));
        assertThat(facts().unseenSinceSpell()).isTrue();
        assertThat(facts().last()).isEqualTo(Last.NONE);
    }

    @Test
    void aLoadSentDuringTheSpellHearsItsFirstWordThereToo() {
        tell(1, report(RELAY, Doing.PLAYING));
        tell(10, offline(Doing.PLAYING));
        loadOver(20, RoomEvent.By.PRESS);

        old(100, Doing.PLAYING);

        assertThat(facts().unseenSinceSpell()).isFalse();
        assertThat(facts().playedThere()).isTrue();
    }

    @Test
    void aLoadSentAfterTheFirstWordHearsNoMoreOfTheSpellThere() {
        tell(1, report(RELAY, Doing.PLAYING));
        tell(10, offline(Doing.PLAYING));
        tell(50, report(RELAY, Doing.STOPPED));
        loadOver(60, RoomEvent.By.MOVE);

        old(70, Doing.PLAYING);

        assertThat(facts().playedThere()).isFalse();
        assertThat(facts().unseenSinceSpell()).isTrue();
    }

    /** A press's own load over the relay's address, whenever its run was told. */
    @ParameterizedTest
    @ValueSource(longs = {10, 12, 16})
    void aPauseBeforeAPresssOwnLoadIsOlderThanThePress(long ranToldAt) {
        tell(1, report(RELAY, Doing.PLAYING));
        tell(10, new RoomEvent.Press(true, false, false));
        if (ranToldAt == 10) {
            room.ran(10, RoomEvent.Did.PLAYED);
        }
        tell(11, report(RELAY, Doing.PLAYING));
        if (ranToldAt == 12) {
            room.ran(12, RoomEvent.Did.PLAYED);
        }
        tell(12, new RoomEvent.LoadSent(RoomEvent.By.PRESS, KEY, DIRECT, Loaded.DIRECT, RELAY, true, seconds(10)));

        old(15, Doing.PAUSED);
        if (ranToldAt == 16) {
            room.ran(16, RoomEvent.Did.PLAYED);
        }

        assertThat(facts().last()).isEqualTo(Last.MUSIC);
    }

    /** A press's load over an album, then our restore over that: each address keeps its own time and whose. */
    @Test
    void eachReplacedAddressKeepsItsOwnTimeAndWhoseLoadReplacedIt() {
        tell(1, report(ALBUM, Doing.PLAYING));
        room.pressed(20, true);
        tell(20, new RoomEvent.LoadSent(RoomEvent.By.PRESS, KEY, RELAY, Loaded.RELAY, ALBUM, true, seconds(20)));
        room.answered(20, Restore.Delivery.ANSWERED, false);
        loadOver(25, RoomEvent.By.RESTORE);

        old(26, Doing.PLAYING);
        old(27, Doing.PAUSED);

        assertThat(facts().last()).isEqualTo(Last.SILENCE);
        assertThat(facts().silencedAt()).isEqualTo(seconds(25) - 1);
    }

    /** Back paused from a spell and restored, the restore answered; then what was said of the old address. */
    @Test
    void theOldPlayAndPauseToldAfterAnAnsweredRestoreEndTheDebt() {
        tell(1, report(RELAY, Doing.PLAYING));
        tell(10, offline(Doing.PLAYING));
        room.reads(130, RELAY, Doing.PAUSED, nobody());
        loadOver(140, RoomEvent.By.RESTORE);
        room.answered(140, Restore.Delivery.ANSWERED, false);

        old(145, Doing.PLAYING);
        old(145, Doing.PAUSED);
        tell(146, report(DIRECT, Doing.TRANSITIONING));
        tell(147, report(DIRECT, Doing.STOPPED));

        assertThat(room.decide(160, seen(DIRECT, Doing.STOPPED), nobody()))
            .isEqualTo(new Restore.Leave(Restore.Why.SILENCED));
    }

    /** Back from a spell with a press made during it, and a PLAYING without an address since. */
    private void pressedInASpellThenHeardOfAgain() {
        tell(1, report(RELAY, Doing.PLAYING));
        tell(10, offline(Doing.PLAYING));
        tell(20, new RoomEvent.Press(true, false, false));
    }

    private void unnamedPlay(long second) {
        tell(second, new RoomEvent.Seen(new Restore.Observation(RELAY, true, false, true, Doing.PLAYING, false),
            nobody(), RoomEvent.From.REPORT, RoomFacts.NEVER));
    }

    /** Seed 1224: an unnamed PLAYING is doubted, and still shows that the room moved. */
    @Test
    void soDoesAPlayThatIsOnlyDoubted() {
        tell(1, report(RELAY, Doing.STOPPED));
        tell(10, offline(Doing.PLAYING));
        loadOver(20, RoomEvent.By.MOVE);

        tell(21, new RoomEvent.Seen(new Restore.Observation(RELAY, true, false, true, Doing.PLAYING, false),
            nobody(), RoomEvent.From.REPORT, RoomFacts.NEVER));
        old(22, Doing.PAUSED);

        assertThat(facts().last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void aPressAsTheSpellBeganIsOlderThanWhatWasToldAfterIt() {
        tell(1, report(RELAY, Doing.STOPPED));
        tell(10, new RoomEvent.Press(true, false, false));
        tell(10, offline(Doing.PLAYING));
        loadOver(20, RoomEvent.By.MOVE);

        old(100, Doing.PLAYING);
        old(101, Doing.PAUSED);

        assertThat(facts().last()).isEqualTo(Last.SILENCE);
    }

    /** Seed 1224: a read after the press found it stopped, a later one paused: the pause is newer. */
    @Test
    void aPressDoesNotStandWhereLooksSinceShowThePauseIsNewer() {
        pressedInASpellThenHeardOfAgain();
        room.reads(30, "", Doing.STOPPED, nobody());
        room.reads(40, RELAY, Doing.PAUSED, nobody());
        loadOver(50, RoomEvent.By.RESTORE);

        unnamedPlay(51);
        old(52, Doing.PAUSED);

        assertThat(facts().last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void itStandsWhereNoLookSinceItFoundTheRoomNotPaused() {
        tell(1, report(RELAY, Doing.PLAYING));
        tell(10, offline(Doing.PLAYING));
        room.reads(15, "", Doing.STOPPED, nobody());
        tell(20, new RoomEvent.Press(true, false, false));
        room.reads(40, RELAY, Doing.PAUSED, nobody());
        loadOver(50, RoomEvent.By.RESTORE);

        unnamedPlay(51);
        old(52, Doing.PAUSED);

        assertThat(facts().last()).isEqualTo(Last.MUSIC);
    }

    @Test
    void norDoesAReportOfItStandInForALook() {
        pressedInASpellThenHeardOfAgain();
        tell(30, report("", Doing.STOPPED));
        room.reads(40, RELAY, Doing.PAUSED, nobody());
        loadOver(50, RoomEvent.By.RESTORE);

        unnamedPlay(51);
        old(52, Doing.PAUSED);

        assertThat(facts().last()).isEqualTo(Last.MUSIC);
    }

    @Test
    void itStandsWhereNoLaterLookFoundItPaused() {
        pressedInASpellThenHeardOfAgain();
        room.reads(30, "", Doing.STOPPED, nobody());
        loadOver(50, RoomEvent.By.RESTORE);

        unnamedPlay(51);
        old(52, Doing.PAUSED);

        assertThat(facts().last()).isEqualTo(Last.MUSIC);
    }

    /** What is at a former address that the debt's load did not replace was chosen, or is older: elsewhere. */
    @Test
    void playingAtAnotherFormerAddressIsPlayingElsewhere() {
        tell(1, report(ALBUM, Doing.PLAYING));
        loadOver(20, RoomEvent.By.MOVE);
        tell(25, offline(Doing.PLAYING));
        loadOver(30, RoomEvent.By.RESTORE);

        tell(100, report(ALBUM, Doing.PLAYING));

        assertThat(facts().playedElsewhere()).isTrue();
        assertThat(facts().playedThere()).isFalse();
    }

    /** With no spell since, a late play at a former address is from before: the room has not gone there since. */
    @Test
    void anOlderPlayToldLateDoesNotSayTheRoomHasGoneElsewhere() {
        tell(1, report(ALBUM, Doing.PLAYING));
        loadOver(20, RoomEvent.By.MOVE);

        tell(30, report(ALBUM, Doing.PLAYING));

        assertThat(facts().playedElsewhere()).isFalse();
    }

    @Test
    void whatWasAskedOfTheRoomLaterStaysAsItIs() {
        playedThenLoadedOver();
        room.pressed(25, false);

        old(30, Doing.PAUSED);

        assertThat(facts().silencedAt()).isEqualTo(seconds(25));
    }
}
