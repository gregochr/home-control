package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.OTHER_RELAY;
import static org.gregochr.home.sonos.command.Rooms.from;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.listening;
import static org.gregochr.home.sonos.command.Rooms.nobody;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.seconds;
import static org.gregochr.home.sonos.command.Rooms.seen;

import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.junit.jupiter.api.Test;

/** Row 20 and section 3: which PAUSED is a person's, after our own pause and after a spell. */
class PausedBackTest {

    private static final String ROOM = "1";

    private long seq;
    private Memory memory = Memory.empty();

    private void tell(long second, RoomEvent what) {
        memory = memory.tell(new Told(new Mark(++seq, seconds(second)), seq, ROOM, what), seconds(second));
    }

    private RoomFacts facts() {
        return memory.of(ROOM);
    }

    private void press(long second, boolean music) {
        tell(second, new RoomEvent.Press(music, false, false));
        tell(second, new RoomEvent.PressRan(seq, music ? RoomEvent.Did.PLAYED : RoomEvent.Did.PAUSED));
    }

    private void reads(long second, String address, Doing doing) {
        tell(second, new RoomEvent.Seen(seen(address, doing), nobody(), RoomEvent.From.READ, RoomFacts.NEVER));
    }

    /** Out of reach from this second, while playing until then. */
    private static RoomEvent offline(long second) {
        return new RoomEvent.Offline(Rooms.KEY, RELAY, Restore.Loaded.RELAY, Doing.PLAYING, seconds(second));
    }

    @Test
    void ourPauseMakesTheRoomKnownPausedBeforeAPressOfTheSameSecondWithNoReport() {
        tell(1, report(RELAY, Doing.PLAYING));
        press(10, false);

        assertThat(facts().pausedBeforePress()).isFalse();
        press(10, true);
        assertThat(facts().pausedBeforePress()).isTrue();
    }

    @Test
    void aPauseSeenOnlyAfterThePressIsNotFromBeforeIt() {
        tell(1, report(RELAY, Doing.PLAYING));
        press(10, true);

        reads(10, RELAY, Doing.PAUSED);

        assertThat(facts().pausedBeforePress()).isFalse();
    }

    /** Out of reach while playing, and the first word back that it is paused at this address. */
    private void backPausedAt(String address) {
        tell(1, report(RELAY, Doing.PLAYING));
        tell(10, offline(10));
        tell(100, report(address, Doing.PAUSED));
    }

    @Test
    void backFromASpellPausedOnOurAddressIsAStateAndNoChange() {
        backPausedAt(RELAY);

        assertThat(facts().last()).isEqualTo(Last.NONE);
        assertThat(facts().unseenSinceSpell()).isTrue();
    }

    @Test
    void soIsAPauseALaterReadFindsWithNothingSeenMoving() {
        tell(1, report(RELAY, Doing.PLAYING));
        tell(10, offline(10));
        tell(100, report(RELAY, Doing.STOPPED));
        reads(101, RELAY, Doing.PAUSED);

        assertThat(facts().last()).isEqualTo(Last.NONE);
    }

    @Test
    void oneSeenAfterItMovedIsAPersons() {
        backPausedAt(RELAY);
        tell(101, report(RELAY, Doing.PLAYING));
        assertThat(facts().unseenSinceSpell()).isFalse();

        tell(102, report(RELAY, Doing.PAUSED));

        assertThat(facts().last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void onAnAddressThatIsNotOursItIsTheirChoice() {
        tell(1, report(ALBUM, Doing.PLAYING));
        tell(10, offline(10));
        reads(100, ALBUM, Doing.STOPPED);
        reads(101, ALBUM, Doing.PAUSED);

        assertThat(facts().last()).isEqualTo(Last.SILENCE);
    }

    /** Our restore's load goes out on the relay. */
    private void loads(long second) {
        tell(second, new RoomEvent.LoadSent(RoomEvent.By.RESTORE, Rooms.KEY, RELAY, Restore.Loaded.RELAY, ALBUM, false,
            RoomFacts.NEVER, seconds(second)));
    }

    /** A report that names no address, right after a load: one read is to say (section 3, (d)). */
    private void reportsUnnamed(long second, Doing doing) {
        Restore.Observation unnamed = new Restore.Observation(RELAY, true, false, true, doing, false);
        tell(second, new RoomEvent.Seen(unnamed, nobody(), RoomEvent.From.REPORT, RoomFacts.NEVER));
    }

    @Test
    void aDoubtedPlayingAfterASpellShowsThatTheRoomMovedSoAPauseIsAPersons() {
        backStoppedAndLoaded();

        reportsUnnamed(102, Doing.PLAYING);
        assertThat(facts().unseenSinceSpell()).isFalse();
        assertThat(facts().said()).isEqualTo(Doing.STOPPED);
        reads(103, RELAY, Doing.PAUSED);

        assertThat(facts().last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void asTheVeryFirstWordOfTheSpellItShowsItTooAndTheLaterWordTakesNothingBack() {
        tell(1, report(RELAY, Doing.PLAYING));
        loads(5);
        tell(10, offline(10));

        reportsUnnamed(20, Doing.PLAYING);
        reads(21, RELAY, Doing.PAUSED);

        assertThat(facts().unseenSinceSpell()).isFalse();
        assertThat(facts().last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void aDoubtedStopShowsNoMovement() {
        backStoppedAndLoaded();

        reportsUnnamed(102, Doing.STOPPED);

        assertThat(facts().unseenSinceSpell()).isTrue();
    }

    /** Seed 495: what may be from before our own pause moves nothing. */
    @Test
    void oneThatMayBeFromBeforeOurOwnPauseMovesNothing() {
        backStoppedAndLoaded();
        press(102, false);

        reportsUnnamed(103, Doing.PLAYING);

        assertThat(facts().unseenSinceSpell()).isTrue();
    }

    /** Back from a spell, the first word STOPPED, and a restore's load out. */
    private void backStoppedAndLoaded() {
        tell(1, report(RELAY, Doing.PLAYING));
        tell(10, offline(10));
        tell(100, report(RELAY, Doing.STOPPED));
        loads(101);
    }

    /** A press's station, direct, replacing another station's relay; then out of reach and back. */
    private void backAfterAPressesLoad() {
        tell(1, report(OTHER_RELAY, Doing.PLAYING));
        press(5, true);
        tell(6, new RoomEvent.LoadSent(RoomEvent.By.PRESS, Rooms.KEY, DIRECT, Restore.Loaded.DIRECT, OTHER_RELAY, true,
            seconds(5), seconds(6)));
        tell(7, new RoomEvent.Answered(seq, Restore.Delivery.ANSWERED, false, false));
        tell(10, offline(10));
    }

    /** A look with our audio going to the room's connection, as a dead one's last bytes may be. */
    private void sounding(long second, String address, Doing doing) {
        Restore.Evidence heard = from(facts().owed(), listening());
        tell(second, new RoomEvent.Seen(seen(address, doing), heard, RoomEvent.From.READ, RoomFacts.NEVER));
    }

    /** Seeds 536 and 1404: the old music failing to come up is chosen by nobody. */
    @Test
    void openingAndThenStoppedOnTheAddressOurLoadWasToReplaceIsNobodysStop() {
        backAfterAPressesLoad();

        sounding(100, OTHER_RELAY, Doing.TRANSITIONING);
        sounding(101, OTHER_RELAY, Doing.TRANSITIONING);
        tell(130, report(OTHER_RELAY, Doing.STOPPED));

        assertThat(facts().last()).isEqualTo(Last.MUSIC);
    }

    @Test
    void seenPlayingThereSinceTheSpellItsStopIsAPersons() {
        backAfterAPressesLoad();

        sounding(100, OTHER_RELAY, Doing.PLAYING);
        sounding(101, OTHER_RELAY, Doing.PLAYING);
        tell(130, report(OTHER_RELAY, Doing.STOPPED));

        assertThat(facts().last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void openingOnAnotherAddressIsEnoughForItsStopToBeAPersons() {
        backAfterAPressesLoad();

        sounding(100, ALBUM, Doing.TRANSITIONING);
        sounding(101, ALBUM, Doing.TRANSITIONING);
        tell(130, report(ALBUM, Doing.STOPPED));

        assertThat(facts().last()).isEqualTo(Last.SILENCE);
    }
}
