package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.nobody;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.seconds;
import static org.gregochr.home.sonos.command.Rooms.seen;

import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.junit.jupiter.api.Test;

/** Version 3, section 3: what is told just after a pause of ours ran may be from before it (seed 495). */
class PauseNewsTest {

    private static final String ROOM = "1";

    private long seq;
    private Memory memory = Memory.empty();

    private void tell(long second, RoomEvent what) {
        memory = memory.tell(new Told(new Mark(++seq, seconds(second)), seq, ROOM, what), seconds(second));
    }

    /** Sounding; a pause of ours runs at second 10, and the speaker says it stopped. */
    private void paused() {
        tell(1, report(RELAY, Doing.PLAYING));
        tell(10, new RoomEvent.Press(false, false, false));
        tell(10, new RoomEvent.PressRan(2, RoomEvent.Did.PAUSED));
        tell(10, report(RELAY, Doing.STOPPED));
    }

    private RoomFacts facts() {
        return memory.of(ROOM);
    }

    private void reads(long second, Doing doing) {
        tell(second, new RoomEvent.Seen(seen(RELAY, doing), nobody(), RoomEvent.From.READ, RoomFacts.NEVER));
    }

    @Test
    void aReportThatItMovesWithinThirtySecondsOfOurPauseChangesNothingAndAsksForARead() {
        for (Doing doing : new Doing[] {Doing.TRANSITIONING, Doing.PLAYING}) {
            memory = Memory.empty();
            seq = 0;
            paused();

            tell(40, report(RELAY, doing));

            assertThat(facts().last()).isEqualTo(Last.SILENCE);
            assertThat(facts().asksARead()).isTrue();
        }
    }

    @Test
    void itIsAStartByAPersonWhereTheReadFindsTheRoomMoving() {
        paused();
        tell(12, report(RELAY, Doing.PLAYING));

        reads(12, Doing.PLAYING);

        assertThat(facts().last()).isEqualTo(Last.MUSIC);
    }

    @Test
    void andNothingWhereTheReadFindsItQuiet() {
        paused();
        tell(12, report(RELAY, Doing.PLAYING));

        reads(12, Doing.STOPPED);

        assertThat(facts().last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void afterThirtySecondsItCountsAtOnce() {
        paused();

        tell(41, report(RELAY, Doing.PLAYING));

        assertThat(facts().last()).isEqualTo(Last.MUSIC);
        assertThat(facts().asksARead()).isFalse();
    }

    @Test
    void aPlayOfOursThatRanSinceEndsIt() {
        paused();
        tell(11, new RoomEvent.Press(true, false, false));
        tell(11, new RoomEvent.PressRan(5, RoomEvent.Did.PLAYED));

        tell(12, report(RELAY, Doing.PLAYING));

        assertThat(facts().asksARead()).isFalse();
    }
}
