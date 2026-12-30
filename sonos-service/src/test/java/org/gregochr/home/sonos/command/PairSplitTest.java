package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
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

/**
 * Version 3, section 21, rule 1: a pair that splits, where both hold our address. A load of ours is out over the pair,
 * the room that follows leaves or is left, and the leader is told it stopped.
 */
class PairSplitTest {

    private static final String LEADER = "1";
    private static final String MEMBER = "2";
    private static final String THIRD = "3";

    private long seq;
    private Memory memory = Memory.empty();

    private void tell(String room, long second, RoomEvent what) {
        memory = memory.tell(new Told(new Mark(++seq, seconds(second)), seq, room, what), seconds(second));
    }

    private Last last(String room) {
        return memory.of(room).last();
    }

    private boolean owes(String room) {
        return memory.of(room).owed() != null;
    }

    private void reads(String room, long second, String address, Doing doing) {
        tell(room, second, new RoomEvent.Seen(seen(address, doing), nobody(), RoomEvent.From.READ, RoomFacts.NEVER));
    }

    /** Both are told that they lead: who left, the topology doesn't say. */
    private void splits(long second) {
        tell(LEADER, second, new RoomEvent.Regrouped(true));
        tell(MEMBER, second, new RoomEvent.Regrouped(true));
    }

    private void stops(long second) {
        tell(LEADER, second, report(DIRECT, Doing.STOPPED));
    }

    @BeforeEach
    void aPairWithOurLoadStillOpening() {
        tell(LEADER, 1, report(RELAY, Doing.PLAYING));
        tell(MEMBER, 2, new RoomEvent.Joined(LEADER));
        tell(LEADER, 3, new RoomEvent.Press(true, false, false));
        long load = seq + 1;
        tell(LEADER, 3, new RoomEvent.LoadSent(RoomEvent.By.PRESS, KEY, DIRECT, Restore.Loaded.DIRECT, RELAY, true,
            seconds(3)));
        tell(LEADER, 3, new RoomEvent.Answered(load, Restore.Delivery.ANSWERED, false));
        reads(LEADER, 4, DIRECT, Doing.TRANSITIONING);
    }

    @Test
    void theRoomThatFollowedIsReadAndTheOtherWaitsForIt() {
        splits(70);

        assertThat(memory.of(MEMBER).asksARead()).isTrue();
        assertThat(memory.of(LEADER).split()).isNotNull();
    }

    /** UG6: the member goes on with the group's music, so the leader left. */
    @ParameterizedTest
    @EnumSource(value = Doing.class, names = {"PLAYING", "TRANSITIONING"})
    void theLeaderLeftWhereTheMemberGoesOnWithTheMusic(Doing doing) {
        splits(70);
        stops(70);

        reads(MEMBER, 71, DIRECT, doing);

        assertThat(last(MEMBER)).isEqualTo(Last.MUSIC);
        assertThat(last(LEADER)).isEqualTo(Last.SILENCE);
        assertThat(owes(LEADER)).isFalse();
        assertThat(owes(MEMBER)).isEqualTo(doing == Doing.TRANSITIONING);
        assertThat(memory.of(MEMBER).asksARead()).isFalse();
        assertThat(memory.of(LEADER).split()).isNull();
    }

    /** UG6, the stop told before the split: the member, which followed then, has it too and loses it. */
    @Test
    void soItIsWithAStopToldBeforeTheSplit() {
        stops(70);
        splits(71);

        reads(MEMBER, 72, DIRECT, Doing.TRANSITIONING);

        assertThat(last(MEMBER)).isEqualTo(Last.MUSIC);
        assertThat(last(LEADER)).isEqualTo(Last.SILENCE);
        assertThat(owes(MEMBER)).isTrue();
    }

    /** UG7: the member does not go on with it, so the stop was a person's. */
    @ParameterizedTest
    @EnumSource(value = Doing.class, names = {"STOPPED", "PAUSED"})
    void theStopIsAPersonsWhereTheMemberDoesNotGoOn(Doing doing) {
        splits(70);
        stops(70);

        reads(MEMBER, 71, DIRECT, doing);

        assertThat(last(LEADER)).isEqualTo(Last.SILENCE);
        assertThat(owes(MEMBER)).isFalse();
        assertThat(owes(LEADER)).isTrue();
        assertThat(memory.of(LEADER).split()).isNull();
    }

    @Test
    void musicAtAnotherAddressIsNotTheGroups() {
        splits(70);

        reads(MEMBER, 71, ALBUM, Doing.PLAYING);

        assertThat(owes(LEADER)).isTrue();
        assertThat(owes(MEMBER)).isFalse();
        assertThat(memory.of(LEADER).split()).isNull();
    }

    /** One read says: what the member is found doing later is its own affair. */
    @Test
    void onlyTheFirstReadAnswers() {
        splits(70);
        reads(MEMBER, 71, DIRECT, Doing.STOPPED);

        reads(MEMBER, 90, DIRECT, Doing.PLAYING);

        assertThat(owes(LEADER)).isTrue();
        assertThat(owes(MEMBER)).isFalse();
    }

    @Test
    void aReportFromTheMemberOnlyAsksForThatRead() {
        splits(70);

        tell(MEMBER, 71, report(DIRECT, Doing.TRANSITIONING));

        assertThat(owes(LEADER)).isTrue();
        assertThat(memory.of(MEMBER).asksARead()).isTrue();
    }

    private Restore.Decision decides(long second) {
        return Restore.decide(memory.of(LEADER), seen(DIRECT, Doing.STOPPED), nobody(), seconds(second), true);
    }

    private void goesOffline(long second) {
        tell(MEMBER, second, new RoomEvent.Offline(KEY, DIRECT, Restore.Loaded.DIRECT, Doing.TRANSITIONING,
            RoomFacts.NEVER));
    }

    /** A group just changed is given its 10 s (row 8), which is as long as the question stays open. */
    @Test
    void theLeadersRestoreWaitsWhileItIsOpen() {
        splits(70);

        assertThat(decides(79)).isEqualTo(new Restore.Wait(seconds(80)));
        assertThat(memory.of(LEADER).beingJudged()).isFalse();
    }

    @Test
    void anOtherRoomThatIsOfflineClosesItAndTheLeaderIsRestored() {
        splits(70);

        goesOffline(71);

        assertThat(memory.of(MEMBER).asksARead()).isFalse();
        assertThat(memory.of(LEADER).split()).isNull();
        assertThat(decides(80)).isEqualTo(new Restore.Send());
    }

    @Test
    void soDoesTenSecondsWithoutAnAnswer() {
        splits(70);
        reads(MEMBER, 71, null, Doing.STOPPED);

        assertThat(memory.of(LEADER).split()).isNotNull();
        assertThat(decides(80)).isEqualTo(new Restore.Send());
    }

    /** As UG7: what the member is found doing after that is its own affair. */
    @Test
    void anAnswerAfterTenSecondsTakesNothing() {
        splits(70);

        reads(MEMBER, 80, DIRECT, Doing.PLAYING);

        assertThat(owes(LEADER)).isTrue();
        assertThat(owes(MEMBER)).isFalse();
        assertThat(memory.of(MEMBER).asksARead()).isFalse();
    }

    @Test
    void theLeaderStoppedIsSilenceWhereTheOtherCannotAnswer() {
        splits(70);
        stops(70);

        goesOffline(71);

        assertThat(last(LEADER)).isEqualTo(Last.SILENCE);
        assertThat(decides(72)).isInstanceOf(Restore.Leave.class);
    }

    @Test
    void anAnswerAtTheSecondTryIsAsGoodAsTheFirst() {
        splits(70);
        stops(70);

        reads(MEMBER, 71, null, Doing.STOPPED);

        assertThat(memory.of(MEMBER).asksARead()).isTrue();
        reads(MEMBER, 79, DIRECT, Doing.PLAYING);
        assertThat(last(LEADER)).isEqualTo(Last.SILENCE);
        assertThat(last(MEMBER)).isEqualTo(Last.MUSIC);
        assertThat(memory.of(LEADER).split()).isNull();
    }

    @Test
    void theQuestionEndsWhereEitherJoinsAGroupAgain() {
        splits(70);

        tell(MEMBER, 71, new RoomEvent.Joined(LEADER));

        assertThat(memory.of(MEMBER).asksARead()).isFalse();
        assertThat(memory.of(LEADER).split()).isNull();
    }

    @Test
    void theQuestionEndsWhereTheLeaderIsToldItLeadsNoMore() {
        splits(70);

        tell(LEADER, 71, new RoomEvent.Regrouped(false));

        assertThat(memory.of(MEMBER).asksARead()).isFalse();
        assertThat(memory.of(LEADER).split()).isNull();
    }

    @Test
    void anOrdinaryHandOverIsNoSplit() {
        tell(LEADER, 70, new RoomEvent.Regrouped(false));
        tell(MEMBER, 70, new RoomEvent.Regrouped(true));

        assertThat(memory.of(MEMBER).asksARead()).isFalse();
        assertThat(memory.of(LEADER).split()).isNull();
    }

    @Test
    void norIsAPairThatLeavesAThirdRoomFollowing() {
        tell(THIRD, 5, new RoomEvent.Joined(LEADER));

        splits(70);

        assertThat(memory.of(MEMBER).asksARead()).isFalse();
        assertThat(memory.of(LEADER).split()).isNull();
    }

    @Test
    void withNothingOwedThereIsNothingToHandOn() {
        reads(LEADER, 40, DIRECT, Doing.PLAYING);

        splits(70);

        assertThat(memory.of(MEMBER).asksARead()).isFalse();
        assertThat(memory.of(LEADER).split()).isNull();
    }
}
