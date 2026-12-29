package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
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
}
