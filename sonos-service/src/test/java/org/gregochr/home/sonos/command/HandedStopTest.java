package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.nobody;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.seconds;
import static org.gregochr.home.sonos.command.Rooms.seen;

import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Version 3, section 21: a leader's STOPPED, and its leaving. */
class HandedStopTest {

    private static final String LEADER = "1";
    private static final String HEIR = "2";

    private long seq;
    private Memory memory = Memory.empty();

    private void tell(String room, long second, RoomEvent what) {
        memory = memory.tell(new Told(new Mark(++seq, seconds(second)), seq, room, what), seconds(second));
    }

    private Last last(String room) {
        return memory.of(room).last();
    }

    private void reads(String room, long second, String address, Doing doing) {
        tell(room, second, new RoomEvent.Seen(seen(address, doing), nobody(), RoomEvent.From.READ, RoomFacts.NEVER));
    }

    private void leaves(long second) {
        tell(LEADER, second, new RoomEvent.Regrouped(false));
        tell(HEIR, second, new RoomEvent.Regrouped(true));
    }

    private void inherits(long second) {
        tell(HEIR, second, new RoomEvent.Inherit(LEADER));
    }

    @BeforeEach
    void aPairPlayingARestoredStation() {
        tell(LEADER, 1, report(RELAY, Doing.PLAYING));
        tell(HEIR, 2, new RoomEvent.Joined(LEADER));
        tell(LEADER, 3, new RoomEvent.Press(true, false, false));
        long load = seq + 1;
        tell(LEADER, 3, new RoomEvent.LoadSent(RoomEvent.By.PRESS, KEY, DIRECT, Restore.Loaded.DIRECT, RELAY, true,
            seconds(3)));
        tell(LEADER, 3, new RoomEvent.Answered(load, Restore.Delivery.ANSWERED, false));
        tell(LEADER, 4, report(DIRECT, Doing.PLAYING));
    }

    @Test
    void aStopToldBeforeTheLeavingIsTheWholeGroups() {
        tell(LEADER, 40, report(DIRECT, Doing.STOPPED));
        leaves(43);
        inherits(43);

        assertThat(last(HEIR)).isEqualTo(Last.SILENCE);
        assertThat(last(LEADER)).isEqualTo(Last.SILENCE);
    }

    /**
     * The same station loaded again, just now, so the report is held back for a read: the leaving overtakes the read.
     */
    @Test
    void soIsOneStillWaitingForItsRead() {
        long load = seq + 1;
        tell(LEADER, 5, new RoomEvent.LoadSent(RoomEvent.By.RESTORE, KEY, DIRECT, Restore.Loaded.DIRECT, DIRECT, true,
            RoomFacts.NEVER, seconds(5)));
        tell(LEADER, 5, new RoomEvent.Answered(load, Restore.Delivery.ANSWERED, false));
        reads(LEADER, 5, DIRECT, Doing.PLAYING);
        tell(LEADER, 6, report(DIRECT, Doing.STOPPED));
        leaves(7);
        inherits(7);

        assertThat(last(HEIR)).isEqualTo(Last.SILENCE);
    }

    @Test
    void oneToldAfterItIsTheLeaversOnly() {
        leaves(40);
        tell(LEADER, 41, report(DIRECT, Doing.STOPPED));
        inherits(42);

        assertThat(last(HEIR)).isEqualTo(Last.MUSIC);
    }

    @ParameterizedTest
    @EnumSource(value = Doing.class, names = {"PLAYING", "TRANSITIONING"})
    void anHeirReadPlayingSinceWasNotStopped(Doing doing) {
        tell(LEADER, 40, report(DIRECT, Doing.STOPPED));
        leaves(41);
        inherits(41);

        reads(HEIR, 42, DIRECT, doing);

        assertThat(last(HEIR)).isEqualTo(Last.MUSIC);
        assertThat(last(LEADER)).isEqualTo(Last.SILENCE);
    }

    /** It may have been sent before the stop. */
    @Test
    void aReportFromTheHeirOnlyAsksForThatRead() {
        tell(LEADER, 40, report(DIRECT, Doing.STOPPED));
        leaves(41);
        inherits(41);

        tell(HEIR, 42, report(DIRECT, Doing.PLAYING));

        assertThat(last(HEIR)).isEqualTo(Last.SILENCE);
        assertThat(memory.of(HEIR).news().doubted()).isNotNull();
        reads(HEIR, 43, DIRECT, Doing.PLAYING);
        assertThat(last(HEIR)).isEqualTo(Last.MUSIC);
    }

    @Test
    void anHeirReadStoppedStaysSilent() {
        tell(LEADER, 40, report(DIRECT, Doing.STOPPED));
        leaves(41);
        inherits(41);

        reads(HEIR, 42, DIRECT, Doing.STOPPED);

        assertThat(last(HEIR)).isEqualTo(Last.SILENCE);
    }

    @Test
    void anHeirReadPlayingWhatIsNotOursShowsNothing() {
        tell(LEADER, 40, report(DIRECT, Doing.STOPPED));
        leaves(41);
        inherits(41);

        reads(HEIR, 42, Rooms.ALBUM, Doing.PLAYING);

        assertThat(memory.of(HEIR).wish().stopHanded()).isTrue();
    }

    /** The leaver may be told that it leads again before the heir takes over: the leaving keeps its own time. */
    @Test
    void theLeaverToldItLeadsDoesNotMoveTheTimeOfItsLeaving() {
        tell(LEADER, 60, new RoomEvent.Regrouped(false));
        tell(LEADER, 61, report(DIRECT, Doing.STOPPED));
        tell(LEADER, 62, new RoomEvent.Regrouped(true));
        tell(HEIR, 63, new RoomEvent.Regrouped(true));
        inherits(63);

        assertThat(last(HEIR)).isEqualTo(Last.MUSIC);
        assertThat(last(LEADER)).isEqualTo(Last.SILENCE);
    }

    /** With nothing owed no hand-over is told: the stop is marked as the follower comes to lead. */
    @Test
    void anHeirToldNoHandOverHasTheStopHandedDownAndAsksForARead() {
        tell(LEADER, 40, report(DIRECT, Doing.STOPPED));
        leaves(40);

        assertThat(memory.of(HEIR).wish().stopHanded()).isTrue();
        assertThat(memory.of(HEIR).asksARead()).isTrue();
        reads(HEIR, 50, DIRECT, Doing.PLAYING);
        assertThat(last(HEIR)).isEqualTo(Last.MUSIC);
        assertThat(memory.of(HEIR).asksARead()).isFalse();
        tell(HEIR, 300, new RoomEvent.Offline(KEY, DIRECT, Restore.Loaded.DIRECT, Doing.PLAYING, seconds(299)));
        assertThat(memory.of(HEIR).owed()).isNotNull();
    }

    @Test
    void itAsksOnceWhateverTheReadFinds() {
        tell(LEADER, 40, report(DIRECT, Doing.STOPPED));
        leaves(40);

        reads(HEIR, 50, DIRECT, Doing.STOPPED);

        assertThat(last(HEIR)).isEqualTo(Last.SILENCE);
        assertThat(memory.of(HEIR).asksARead()).isFalse();
    }

    @Test
    void aReadFromNoLaterThanTheStopAnswersNothing() {
        tell(LEADER, 40, report(DIRECT, Doing.STOPPED));
        leaves(40);

        reads(HEIR, 40, DIRECT, Doing.STOPPED);

        assertThat(memory.of(HEIR).asksARead()).isTrue();
    }

    @Test
    void theRoomThatLedAllAlongIsHandedNothing() {
        tell(LEADER, 40, report(DIRECT, Doing.STOPPED));
        tell(LEADER, 41, new RoomEvent.Regrouped(true));

        assertThat(memory.of(LEADER).wish().stopHanded()).isFalse();
        assertThat(memory.of(LEADER).asksARead()).isFalse();
    }

    /** A restore goes out over the pair, and the room is opening it: the group moves, and the debt is open. */
    private void opensAgain() {
        long load = seq + 1;
        tell(LEADER, 30, new RoomEvent.LoadSent(RoomEvent.By.PRESS, KEY, DIRECT, Restore.Loaded.DIRECT, DIRECT, true,
            seconds(30)));
        tell(LEADER, 30, new RoomEvent.Answered(load, Restore.Delivery.ANSWERED, false));
        reads(LEADER, 31, DIRECT, Doing.TRANSITIONING);
    }

    /** The group was moving, so the heir should be playing: found stopped, the group was stopped. */
    @ParameterizedTest
    @EnumSource(value = Doing.class, names = {"STOPPED", "PAUSED"})
    void anHeirOfAMovingGroupReadQuietWasStopped(Doing doing) {
        opensAgain();
        leaves(40);
        inherits(40);

        reads(HEIR, 42, DIRECT, doing);

        assertThat(last(HEIR)).isEqualTo(Last.SILENCE);
    }

    @Test
    void openingSaysNothingYet() {
        opensAgain();
        leaves(40);
        inherits(40);

        reads(HEIR, 42, DIRECT, Doing.TRANSITIONING);
        assertThat(last(HEIR)).isEqualTo(Last.MUSIC);
        reads(HEIR, 43, DIRECT, Doing.STOPPED);

        assertThat(last(HEIR)).isEqualTo(Last.SILENCE);
    }

    @Test
    void onlyTheFirstReadThatSaysCounts() {
        opensAgain();
        leaves(40);
        inherits(40);

        reads(HEIR, 42, DIRECT, Doing.PLAYING);
        reads(HEIR, 90, DIRECT, Doing.STOPPED);

        assertThat(memory.of(HEIR).leftMoving()).isEqualTo(RoomFacts.NEVER);
    }

    /** A group that was not moving: its heir is quiet because of what is owed, and gets its music. */
    @Test
    void anHeirOfAQuietGroupReadStoppedWasNotStopped() {
        opensAgain();
        tell(LEADER, 40, new RoomEvent.Offline(KEY, DIRECT, Restore.Loaded.DIRECT, Doing.PLAYING, seconds(40)));
        leaves(41);
        inherits(41);

        reads(HEIR, 42, DIRECT, Doing.STOPPED);

        assertThat(last(HEIR)).isEqualTo(Last.MUSIC);
    }

    private void away(String room, long second) {
        tell(room, second, new RoomEvent.Offline(KEY, DIRECT, Restore.Loaded.DIRECT, Doing.PLAYING, seconds(second)));
    }

    private void presses(String room, long second) {
        tell(room, second, new RoomEvent.Press(true, false, false));
    }

    /** Rule 4 is about a group that was quiet with nothing to explain it: a press on the heir since explains it. */
    @Test
    void aPressOnTheHeirSinceTheLeaveIsNotLost() {
        opensAgain();
        leaves(40);
        inherits(40);
        presses(HEIR, 41);

        reads(HEIR, 42, DIRECT, Doing.STOPPED);

        assertThat(last(HEIR)).isEqualTo(Last.MUSIC);
    }

    @Test
    void norOneBetweenTheLeaveAndTheHandOver() {
        opensAgain();
        leaves(40);
        presses(HEIR, 40);
        inherits(41);

        reads(HEIR, 42, DIRECT, Doing.STOPPED);

        assertThat(last(HEIR)).isEqualTo(Last.MUSIC);
    }

    @Test
    void aSpellOfTheHeirSinceTheLeaveExplainsItsStop() {
        opensAgain();
        leaves(40);
        inherits(40);
        away(HEIR, 41);

        reads(HEIR, 50, DIRECT, Doing.STOPPED);
        reads(HEIR, 60, DIRECT, Doing.STOPPED);

        assertThat(last(HEIR)).isEqualTo(Last.MUSIC);
    }

    @Test
    void soDoesBeingAwayWhileItHappened() {
        opensAgain();
        away(HEIR, 35);
        leaves(40);
        inherits(40);

        reads(HEIR, 50, DIRECT, Doing.STOPPED);

        assertThat(last(HEIR)).isEqualTo(Last.MUSIC);
    }

    @Test
    void andComingBackOnlyAfterTheLeave() {
        opensAgain();
        away(HEIR, 35);
        leaves(40);
        tell(HEIR, 41, report(DIRECT, Doing.STOPPED));
        inherits(42);

        reads(HEIR, 43, DIRECT, Doing.STOPPED);

        assertThat(last(HEIR)).isEqualTo(Last.MUSIC);
    }

    @Test
    void aLoadOfOursToTheHeirExplainsItsStop() {
        opensAgain();
        leaves(40);
        inherits(40);
        tell(HEIR, 41, new RoomEvent.LoadSent(RoomEvent.By.RESTORE, KEY, DIRECT, Restore.Loaded.DIRECT, DIRECT, true,
            RoomFacts.NEVER, seconds(41)));

        reads(HEIR, 42, DIRECT, Doing.STOPPED);

        assertThat(last(HEIR)).isEqualTo(Last.MUSIC);
    }

    @Test
    void theLeaverIsNeverHeldToIt() {
        opensAgain();
        leaves(40);
        inherits(40);
        tell(LEADER, 50, new RoomEvent.Regrouped(true));
        away(LEADER, 4000);

        reads(LEADER, 4800, DIRECT, Doing.STOPPED);

        assertThat(last(LEADER)).isEqualTo(Last.MUSIC);
    }

    @Test
    void norIsAnHeirThatHasSinceLeftItself() {
        opensAgain();
        leaves(40);
        inherits(40);
        tell(HEIR, 41, new RoomEvent.Regrouped(false));
        tell(HEIR, 42, new RoomEvent.Regrouped(true));

        reads(HEIR, 43, DIRECT, Doing.STOPPED);

        assertThat(last(HEIR)).isEqualTo(Last.MUSIC);
    }

    @Test
    void aGroupThatMovedSomethingElseWasNotMovingTheDebtsMusic() {
        opensAgain();
        reads(LEADER, 35, Rooms.ALBUM, Doing.PLAYING);
        leaves(40);
        inherits(40);

        reads(HEIR, 42, DIRECT, Doing.STOPPED);

        assertThat(last(HEIR)).isEqualTo(Last.MUSIC);
    }

    /** Seed 3823: moving at the station's own address, while the load for the relay's was never answered. */
    @Test
    void movingOnTheStationAtItsOtherAddressIsMovingOnTheDebtsMusic() {
        tell(LEADER, 30, new RoomEvent.LoadSent(RoomEvent.By.PRESS, KEY, RELAY, Restore.Loaded.RELAY, DIRECT, true,
            seconds(30)));
        reads(LEADER, 35, DIRECT, Doing.PLAYING);
        tell(LEADER, 36, new RoomEvent.Judged(Restore.Cause.LOADED, seconds(30), KEY, RELAY, Restore.Loaded.RELAY,
            seconds(35)));
        leaves(40);
        inherits(40);

        reads(HEIR, 42, DIRECT, Doing.STOPPED);

        assertThat(last(HEIR)).isEqualTo(Last.SILENCE);
    }
}
