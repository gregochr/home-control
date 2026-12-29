package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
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

    @Test
    void openingThereAfterASpellMovedButDidNotPlay() {
        playedThenLoadedOver();
        tell(25, offline(Doing.PLAYING));

        old(100, Doing.TRANSITIONING);

        assertThat(facts().unseenSinceSpell()).isFalse();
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

    @Test
    void whatWasAskedOfTheRoomLaterStaysAsItIs() {
        playedThenLoadedOver();
        room.pressed(25, false);

        old(30, Doing.PAUSED);

        assertThat(facts().silencedAt()).isEqualTo(seconds(25));
    }
}
