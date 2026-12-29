package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.judged;
import static org.gregochr.home.sonos.command.Rooms.load;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.seconds;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.junit.jupiter.api.Test;

/** What the memory keeps, and in what order. */
class MemoryTest {

    private static final String ROOM = "1";

    private static Told told(long seq, long second, RoomEvent what) {
        return new Told(new Mark(seq, seconds(second)), seq, ROOM, what);
    }

    private static Memory tell(Memory memory, Told told, long now) {
        return memory.tell(told, seconds(now));
    }

    private static Told press(long seq, long second, boolean music) {
        return told(seq, second, new RoomEvent.Press(music, false, false));
    }

    private static Told toggle(long seq, long second, boolean music) {
        return told(seq, second, new RoomEvent.Press(music, false, true));
    }

    private static Told ran(long seq, long second, long press, RoomEvent.Did did) {
        return new Told(new Mark(seq, seconds(second)), press, ROOM, new RoomEvent.PressRan(press, did));
    }

    @Test
    void aRoomNothingWasToldOfIsFresh() {
        assertThat(Memory.empty().of(ROOM)).isEqualTo(RoomFacts.fresh());
    }

    @Test
    void anEventToldLateGoesToItsPlace() {
        Told pause = press(2, 2, false);
        Told play = press(1, 1, true);

        Memory late = tell(tell(Memory.empty(), pause, 2), play, 3);

        assertThat(late.of(ROOM).last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void anEventToldTwiceIsNothing() {
        Memory once = tell(Memory.empty(), press(1, 1, false), 1);

        assertThat(tell(once, press(1, 1, false), 5)).isSameAs(once);
    }

    @Test
    void theSameNumberOfAnotherKindOrRoomOrCauseIsAnotherEvent() {
        Memory memory = tell(Memory.empty(), press(1, 1, false), 1);

        Memory other = tell(memory, new Told(new Mark(2, seconds(2)), 1, ROOM, new RoomEvent.Waiting(true)), 2);
        assertThat(other.of(ROOM).commandWaiting()).isTrue();
        Memory elsewhere = tell(memory, new Told(new Mark(2, seconds(2)), 1, "2",
            new RoomEvent.Press(true, false, false)), 2);
        assertThat(elsewhere.of("2").last()).isEqualTo(Last.MUSIC);
        Memory lost = tell(Memory.empty(), new Told(new Mark(3, seconds(3)), 1, ROOM, judged(Cause.LEFT_OVER, 3)), 3);
        Memory failed = tell(lost, new Told(new Mark(4, seconds(4)), 1, ROOM, judged(Cause.STATION_FAILED, 4)), 4);
        assertThat(failed.of(ROOM).owed().cause()).isEqualTo(Cause.STATION_FAILED);
        assertThat(tell(failed, new Told(new Mark(5, seconds(5)), 1, ROOM, judged(Cause.LEFT_OVER, 5)), 5))
            .isSameAs(failed);
    }

    @Test
    void anEventOverThirtySecondsOldIsNothingAndCounted() {
        Memory edge = tell(Memory.empty(), press(1, 1, false), 31);
        Memory over = tell(Memory.empty(), press(1, 1, false), 32);

        assertThat(edge.of(ROOM).last()).isEqualTo(Last.SILENCE);
        assertThat(edge.stale()).isZero();
        assertThat(over.of(ROOM).last()).isEqualTo(Last.NONE);
        assertThat(over.stale()).isEqualTo(1);
    }

    @Test
    void whatIsOlderThanTheFactsFromBeforeTheEventsKeptCannotBePlaced() {
        Memory memory = tell(tell(Memory.empty(), press(5, 1, false), 1), press(6, 60, true), 60);

        assertThat(memory.recent()).hasSize(1);
        assertThat(memory.base()).containsKey(ROOM);
        Memory before = tell(memory, press(4, 59, false), 60);
        assertThat(before.stale()).isEqualTo(1);
        assertThat(tell(memory, press(7, 59, false), 60).stale()).isZero();
    }

    @Test
    void eventsAreFoldedIntoTheFactsBeforeOnlyAfterFortySeconds() {
        Memory memory = tell(Memory.empty(), press(1, 0, false), 0);

        assertThat(tell(memory, press(2, 40, true), 40).recent()).hasSize(2);
        assertThat(tell(memory, press(2, 41, true), 41).recent()).hasSize(1);
    }

    @Test
    void aPlayOrPauseThatRanAndDidNothingIsAsThoughItHadNeverBeen() {
        Memory music = tell(tell(Memory.empty(), press(1, 1, true), 1), toggle(2, 2, false), 2);
        Memory silence = tell(tell(Memory.empty(), press(1, 1, false), 1), toggle(2, 2, true), 2);

        assertThat(tell(music, ran(3, 3, 2, RoomEvent.Did.NOTHING), 3).of(ROOM).last()).isEqualTo(Last.MUSIC);
        assertThat(tell(silence, ran(3, 3, 2, RoomEvent.Did.NOTHING), 3).of(ROOM).last()).isEqualTo(Last.SILENCE);
        // Also when the run is told before the press it names.
        Memory early = tell(tell(Memory.empty(), press(1, 1, true), 1), ran(3, 3, 2, RoomEvent.Did.NOTHING), 3);
        assertThat(tell(early, toggle(2, 2, false), 4).of(ROOM).last()).isEqualTo(Last.MUSIC);
        assertThat(tell(music, ran(3, 3, 2, RoomEvent.Did.PLAYED), 3).of(ROOM).last()).isEqualTo(Last.MUSIC);
    }

    @Test
    void aPauseThatFindsTheRoomSilentIsStillAPause() {
        Memory music = tell(tell(Memory.empty(), press(1, 1, true), 1), press(2, 2, false), 2);

        assertThat(tell(music, ran(3, 3, 2, RoomEvent.Did.NOTHING), 3).of(ROOM).last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void theHeirIsGivenWhatTheOtherRoomHadAtThatPointOfTheOrder() {
        Memory memory = Memory.empty();
        memory = tell(memory, told(1, 1, load(RoomEvent.By.MOVE, RELAY, false)), 1);
        memory = tell(memory, new Told(new Mark(3, seconds(3)), 3, "2", new RoomEvent.Inherit(ROOM)), 3);
        // Told after the hand-over, happened before it: the heir has it too.
        memory = tell(memory, told(2, 2, new RoomEvent.Press(false, false, false)), 4);

        assertThat(memory.of("2").owed()).isNotNull();
        assertThat(memory.of("2").last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void aDebtHandedOnIsOwedInOneRoomOnly() {
        Memory memory = tell(Memory.empty(), told(1, 1, load(RoomEvent.By.MOVE, RELAY, false)), 1);
        memory = tell(memory, new Told(new Mark(2, seconds(2)), 2, "2", new RoomEvent.Inherit(ROOM)), 2);
        long debt = memory.of(ROOM).owed().number();
        memory = tell(memory, told(3, 3, new RoomEvent.Left(Restore.Why.HANDED_ON, debt, seconds(3))), 3);

        assertThat(memory.of(ROOM).owed()).isNull();
        assertThat(memory.of("2").owed().number()).isEqualTo(debt);
    }

    @Test
    void aRoomThatJoinsHasTheGroupsRecordFromThen() {
        Memory memory = tell(Memory.empty(), told(1, 1, report(RELAY, Doing.PLAYING)), 1);
        memory = tell(memory, press(2, 2, false), 2);
        memory = tell(memory, new Told(new Mark(3, seconds(3)), 3, "2", new RoomEvent.Joined(ROOM)), 3);

        assertThat(memory.of("2").last()).isEqualTo(Last.SILENCE);
        assertThat(memory.of("2").leads()).isFalse();
        assertThat(memory.of("2").address()).isEqualTo(RELAY);
        assertThat(memory.of("2").lastKey()).isNotEqualTo(KEY);
    }
}
