package org.gregochr.home.sonos.command;

import java.util.List;
import java.util.ArrayList;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.plainPlay;
import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.judged;
import static org.gregochr.home.sonos.command.Rooms.load;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.seconds;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Loaded;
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

    private static Memory tellRoom(Memory memory, long seq, String room, RoomEvent what) {
        return tell(memory, new Told(new Mark(seq, seconds(seq)), seq, room, what), seq);
    }

    @Test
    void whatIsWantedOfALeaderIsWantedOfEveryRoomThatJoinedItAndOfNoOther() {
        Memory joined = tellRoom(Memory.empty(), 1, "2", new RoomEvent.Joined(ROOM));

        Memory paused = tellRoom(joined, 2, ROOM, new RoomEvent.Press(false, false, false));
        assertThat(paused.of("2").last()).isEqualTo(Last.SILENCE);
        assertThat(paused.of("3").last()).isEqualTo(Last.NONE);
        // An act seen at the leader is the group's too.
        Memory started = tellRoom(tellRoom(paused, 3, ROOM, report(RELAY, Doing.STOPPED)), 4, ROOM,
            report(RELAY, Doing.PLAYING));
        assertThat(started.of("2").last()).isEqualTo(Last.MUSIC);
        // Out of the group, it takes its own.
        Memory left = tellRoom(tellRoom(started, 5, "2", new RoomEvent.Regrouped(true)), 6, ROOM,
            new RoomEvent.Press(false, false, false));
        assertThat(left.of("2").last()).isEqualTo(Last.MUSIC);
        // One that is told it does not lead is still of the group it joined.
        Memory still = tellRoom(tellRoom(started, 5, "2", new RoomEvent.Regrouped(false)), 6, ROOM,
            new RoomEvent.Press(false, false, false));
        assertThat(still.of("2").last()).isEqualTo(Last.SILENCE);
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
        Memory memory = tell(tell(Memory.empty(), press(5, 1, false), 1), press(6, 62, true), 62);

        assertThat(memory.recent()).hasSize(1);
        assertThat(memory.base()).containsKey(ROOM);
        Memory before = tell(memory, press(4, 61, false), 62);
        assertThat(before.stale()).isEqualTo(1);
        assertThat(tell(memory, press(7, 61, false), 62).stale()).isZero();
    }

    @Test
    void eventsAreFoldedIntoTheFactsBeforeOnlyAfterSixtySeconds() {
        Memory memory = tell(Memory.empty(), press(1, 0, false), 0);

        assertThat(tell(memory, press(2, 60, true), 60).recent()).hasSize(2);
        assertThat(tell(memory, press(2, 61, true), 61).recent()).hasSize(1);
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

    /** Room 2 takes the music over from the room that leads at this point. */
    private static Told inherits(long seq) {
        return new Told(new Mark(seq, seconds(seq)), seq, "2", new RoomEvent.Inherit(ROOM));
    }

    @Test
    void aDebtHandedOnIsOwedInOneRoomOnlyAndTheLoadStaysWithItsSpeaker() {
        Memory memory = tell(Memory.empty(), told(1, 1, load(RoomEvent.By.MOVE, RELAY, false)), 1);
        memory = tell(memory, inherits(2), 2);

        assertThat(memory.of(ROOM).owed()).isNull();
        assertThat(memory.of(ROOM).loads()).containsOnlyKeys(1L);
        assertThat(memory.of("2").owed()).isNotNull();
        assertThat(memory.of("2").loads()).isEmpty();
    }

    @Test
    void anAnswerFindsItsDebtWhereverItIsNow() {
        Memory memory = tell(Memory.empty(), told(1, 1, load(RoomEvent.By.MOVE, RELAY, false)), 1);
        memory = tell(memory, inherits(2), 2);
        Memory other = tell(memory, told(3, 3, new RoomEvent.Answered(9, Restore.Delivery.ANSWERED, false)), 3);
        memory = tell(memory, told(3, 3, new RoomEvent.Answered(1, Restore.Delivery.ANSWERED, false)), 3);

        assertThat(other.of("2").owed().delivery()).isEqualTo(Restore.Delivery.UNSURE);
        assertThat(memory.of("2").owed().delivery()).isEqualTo(Restore.Delivery.ANSWERED);
        assertThat(memory.of(ROOM).loads()).isEmpty();
        assertThat(memory.of(ROOM).owed()).isNull();
    }

    @Test
    void whatIsKeptForAnHeirGoesToOneHeirOnly() {
        Memory memory = tell(Memory.empty(), told(1, 1, load(RoomEvent.By.MOVE, RELAY, false)), 1);
        memory = tell(memory, told(2, 2, RoomEvent.Left.of(Restore.Why.CHOSEN_ELSE, memory.of(ROOM).owed(), seconds(2))), 2);
        memory = tell(memory, inherits(3), 3);
        memory = tell(memory, new Told(new Mark(4, seconds(4)), 4, "3", new RoomEvent.Inherit(ROOM)), 4);

        assertThat(memory.of("2").owed()).isNotNull();
        assertThat(memory.of("3").owed()).isNull();
        assertThat(memory.of(ROOM).kept()).isNull();
    }

    @Test
    void aRoomThatJoinsKeepsWhatWasSentToItsOwnSpeaker() {
        Memory memory = tell(Memory.empty(), told(1, 1, load(RoomEvent.By.MOVE, RELAY, false)), 1);
        memory = tell(memory, new Told(new Mark(2, seconds(2)), 2, "2", load(RoomEvent.By.MOVE, DIRECT, false)), 2);
        memory = tell(memory, new Told(new Mark(3, seconds(3)), 3, "2", new RoomEvent.Joined(ROOM)), 3);

        assertThat(memory.of("2").loads()).containsOnlyKeys(2L);
        assertThat(memory.of(ROOM).loads()).containsOnlyKeys(1L);
    }

    @Test
    void aRoomThatJoinsHasTheGroupsRecordFromThen() {
        Memory memory = tell(Memory.empty(), told(1, 1, report(RELAY, Doing.PLAYING)), 1);
        memory = tell(memory, press(2, 2, false), 2);
        memory = tell(memory, new Told(new Mark(3, seconds(3)), 3, "2", new RoomEvent.Joined(ROOM)), 3);

        assertThat(memory.of("2").last()).isEqualTo(Last.SILENCE);
        assertThat(memory.of("2").leads()).isFalse();
        // Section 4: what a speaker said, the address it holds with it, is its own; this one has said nothing.
        assertThat(memory.of("2").address()).isNull();
        assertThat(memory.of("2").lastKey()).isNotEqualTo(KEY);
    }

    @Test
    void aJoinersOwnLoadThatLandsIntoAGroupThatNeverLoadedOwesWhatWasSent() {
        Memory memory = tell(Memory.empty(), new Told(new Mark(1, seconds(1)), 1, "2",
            load(RoomEvent.By.MOVE, RELAY, false)), 1);
        memory = tell(memory, new Told(new Mark(2, seconds(2)), 1, "2",
            new RoomEvent.Answered(1, Restore.Delivery.UNSURE, false)), 2);
        memory = tell(memory, new Told(new Mark(3, seconds(3)), 3, "2", new RoomEvent.Joined(ROOM)), 3);
        memory = tell(memory, new Told(new Mark(4, seconds(34)), 4, "2", report(RELAY, Doing.STOPPED)), 34);

        assertThat(memory.of("2").owed().key()).isEqualTo(KEY);
    }

    @Test
    void anUnansweredAddressCountsForTenMinutesFromItsSendAndNoLonger() {
        Memory sent = tell(tell(Memory.empty(), told(1, 1, load(RoomEvent.By.MOVE, RELAY, false)), 1),
            told(2, 2, new RoomEvent.Answered(1, Restore.Delivery.UNSURE, false)), 2);
        Told before = new Told(new Mark(3, seconds(600)), 3, ROOM, report(RELAY, Doing.STOPPED));
        Told after = new Told(new Mark(3, seconds(601)), 3, ROOM, report(RELAY, Doing.STOPPED));

        assertThat(tell(sent, before, 600).of(ROOM).aliveAt()).isEqualTo(seconds(600));
        assertThat(tell(sent, after, 601).of(ROOM).aliveAt()).isEqualTo(RoomFacts.NEVER);
    }

    @Test
    void ourQuietSwapUsesUpEveryUnansweredAddressAndItsStopIsOurs() {
        Memory memory = tell(tell(Memory.empty(), told(1, 1, load(RoomEvent.By.MOVE, DIRECT, false)), 1),
            told(2, 2, new RoomEvent.Answered(1, Restore.Delivery.UNSURE, false)), 2);
        memory = tell(memory, told(3, 3, report(RELAY, Doing.PLAYING)), 3);
        memory = tell(memory, told(4, 4, new RoomEvent.QuietSwap()), 4);
        memory = tell(memory, told(5, 5, report(DIRECT, Doing.STOPPED)), 5);

        assertThat(memory.of(ROOM).unanswered()).isEmpty();
        assertThat(memory.of(ROOM).aliveAt()).isEqualTo(RoomFacts.NEVER);
        assertThat(memory.of(ROOM).wish().act()).isNull();
    }

    @Test
    void aRestoresOwnLandingIsNoSignOfLife() {
        Memory memory = tell(Memory.empty(), told(1, 1, load(RoomEvent.By.MOVE, RELAY, false)), 1);
        memory = tell(memory, told(2, 2, new RoomEvent.LoadSent(RoomEvent.By.RESTORE, KEY, DIRECT, Loaded.DIRECT,
            RELAY, false, RoomFacts.NEVER, seconds(2))), 2);
        memory = tell(memory, told(3, 3, new RoomEvent.Answered(2, Restore.Delivery.UNSURE, false)), 3);
        memory = tell(memory, told(4, 34, report(DIRECT, Doing.STOPPED)), 34);

        assertThat(memory.of(ROOM).owed().delivery()).isEqualTo(Restore.Delivery.ANSWERED);
        assertThat(memory.of(ROOM).aliveAt()).isEqualTo(RoomFacts.NEVER);
    }

    /** A press at 1 s whose load is answered, then restores at these seconds, each answered. */
    private static Memory restoredAt(long... restores) {
        Memory memory = tell(Memory.empty(), told(1, 1, new RoomEvent.Press(true, false, false)), 1);
        memory = tell(memory, told(2, 1, load(RoomEvent.By.PRESS, RELAY, false)), 1);
        memory = tell(memory, told(3, 1, new RoomEvent.Answered(2, Restore.Delivery.ANSWERED, false)), 1);
        long seq = 4;
        for (long at : restores) {
            memory = tell(memory, told(seq, at, new RoomEvent.LoadSent(RoomEvent.By.RESTORE, KEY, DIRECT,
                Loaded.DIRECT, RELAY, false, RoomFacts.NEVER, seconds(at))), at);
            memory = tell(memory, told(seq + 1, at, new RoomEvent.Answered(seq, Restore.Delivery.ANSWERED, false)), at);
            seq += 2;
        }
        return memory;
    }

    private static RoomEvent lostWithSoundAt(long second) {
        return new RoomEvent.Offline(KEY, DIRECT, Loaded.DIRECT, Doing.STOPPED, seconds(second));
    }

    @Test
    void aNewAgeCountsTheRestoresSentSinceTheRoomWasLastAlive() {
        Memory memory = tell(restoredAt(12, 30, 40), told(20, 45, lostWithSoundAt(15)), 45);

        assertThat(memory.of(ROOM).owed().madeAt()).isEqualTo(seconds(15));
        assertThat(memory.of(ROOM).owed().tries()).isEqualTo(2);
    }

    @Test
    void soundAfterTheRestoresGivesALaterLossAllFiveAgain() {
        Memory memory = tell(restoredAt(12, 30, 40), told(20, 55, lostWithSoundAt(50)), 55);

        assertThat(memory.of(ROOM).owed().madeAt()).isEqualTo(seconds(50));
        assertThat(memory.of(ROOM).owed().tries()).isZero();
    }

    @Test
    void landingsOfRestoresCarryNoDebtPastTenMinutesFromTheLastSoundOrPress() {
        Memory memory = restoredAt();
        for (long at = 50, seq = 4; at < 550; at += 100, seq += 3) {
            memory = tell(memory, told(seq, at, new RoomEvent.LoadSent(RoomEvent.By.RESTORE, KEY, DIRECT,
                Loaded.DIRECT, RELAY, false, RoomFacts.NEVER, seconds(at))), at);
            memory = tell(memory, told(seq + 1, at, new RoomEvent.Answered(seq, Restore.Delivery.UNSURE, false)), at);
            memory = tell(memory, told(seq + 2, at + 1, report(DIRECT, Doing.STOPPED)), at + 1);
        }
        memory = tell(memory, told(90, 560, lostWithSoundAt(1)), 560);

        RoomFacts facts = memory.of(ROOM);
        assertThat(facts.owed().madeAt()).isEqualTo(seconds(1));
        assertThat(Restore.decide(facts, Restore.Observation.none(), Restore.Evidence.none(), seconds(601)))
            .isEqualTo(new Restore.Leave(Restore.Why.EXPIRED));
    }

    /** Out of reach with a debt, then seen like this, with or without audio going to it, and then stopped there. */
    private static RoomFacts.Last stoppedAfterASpell(String movingAt, Doing moving, boolean audio, String stoppedAt) {
        Memory memory = tell(restoredAt(), told(10, 20, lostWithSoundAt(15)), 20);
        // The first word after the spell: what the relay counts from is set by it.
        memory = tell(memory, told(11, 25, report("", Doing.STOPPED)), 25);
        long from = memory.of(ROOM).owed().from();
        Restore.Evidence heard = audio
            ? new Restore.Evidence(from, true, true, true, true, true, false, Restore.Ended.NONE)
            : Restore.Evidence.none();
        memory = tell(memory, told(12, 30, new RoomEvent.Seen(Rooms.seen(movingAt, moving), heard,
            RoomEvent.From.REPORT, false)), 30);
        return tell(memory, told(13, 40, report(stoppedAt, Doing.STOPPED)), 40).of(ROOM).wish().last();
    }

    private static RoomFacts.Last stoppedWhereItMoved(String address, boolean audio) {
        return stoppedAfterASpell(address, Doing.PLAYING, audio, address);
    }

    @Test
    void afterASpellARelayOfOursWithNoAudioGoingToItIsStillOurs() {
        assertThat(stoppedWhereItMoved(Rooms.OTHER_RELAY, false)).isEqualTo(RoomFacts.Last.MUSIC);
        assertThat(stoppedAfterASpell(Rooms.OTHER_RELAY, Doing.TRANSITIONING, false, Rooms.OTHER_RELAY))
            .isEqualTo(RoomFacts.Last.MUSIC);
    }

    @Test
    void afterASpellARelayWithAudioGoingToItWasChosen() {
        assertThat(stoppedWhereItMoved(Rooms.OTHER_RELAY, true)).isEqualTo(RoomFacts.Last.SILENCE);
    }

    @Test
    void afterASpellTheDebtsOwnStationOnItsOwnAddressIsOurs() {
        // Seen PLAYING there it has sound, and the debt is paid: until then it is opening.
        assertThat(stoppedAfterASpell(DIRECT, Doing.TRANSITIONING, false, DIRECT)).isEqualTo(RoomFacts.Last.MUSIC);
    }

    @Test
    void afterASpellAnotherStationsOwnAddressWasChosen() {
        assertThat(stoppedWhereItMoved(Rooms.OTHER_DIRECT, false)).isEqualTo(RoomFacts.Last.SILENCE);
    }

    @Test
    void afterASpellAStopOnAnAddressThatIsNotOursIsAPersons() {
        assertThat(stoppedWhereItMoved(Rooms.OTHER, false)).isEqualTo(RoomFacts.Last.SILENCE);
        assertThat(stoppedAfterASpell(Rooms.OTHER, Doing.TRANSITIONING, false, Rooms.OTHER))
            .isEqualTo(RoomFacts.Last.SILENCE);
    }

    @Test
    void afterASpellOnlyAStopWhereItWasSeenGoingIsAPersons() {
        assertThat(stoppedAfterASpell(ALBUM, Doing.PLAYING, false, DIRECT)).isEqualTo(RoomFacts.Last.MUSIC);
        assertThat(stoppedAfterASpell(ALBUM, Doing.PLAYING, false, "")).isEqualTo(RoomFacts.Last.MUSIC);
        assertThat(stoppedAfterASpell(ALBUM, Doing.PLAYING, false, Rooms.OTHER_RELAY)).isEqualTo(RoomFacts.Last.MUSIC);
    }

    /** A move's load, music pressed and the room seen going at these seconds, then found stopped by a read. */
    private static RoomFacts.Last foundStopped(long pressedAt, long seenGoingAt) {
        Memory memory = tell(Memory.empty(), told(1, 1, load(RoomEvent.By.MOVE, DIRECT, false)), 1);
        memory = tell(memory, told(2, 1, new RoomEvent.Answered(1, Restore.Delivery.ANSWERED, false)), 1);
        RoomEvent press = new RoomEvent.Press(true, false, false);
        RoomEvent going = report(DIRECT, Doing.TRANSITIONING);
        boolean pressFirst = pressedAt <= seenGoingAt;
        memory = tell(memory, told(3, Math.min(pressedAt, seenGoingAt), pressFirst ? press : going),
            Math.min(pressedAt, seenGoingAt));
        memory = tell(memory, told(4, Math.max(pressedAt, seenGoingAt), pressFirst ? going : press),
            Math.max(pressedAt, seenGoingAt));
        return tell(memory, told(5, 30, Rooms.look(Rooms.seen(DIRECT, Doing.STOPPED))), 30).of(ROOM).wish().last();
    }

    @Test
    void aStopFoundByAReadIsAPersonsIfNoMusicWasPressedSinceTheRoomWasSeenGoing() {
        assertThat(foundStopped(10, 20)).isEqualTo(RoomFacts.Last.SILENCE);
    }

    @Test
    void aStopFoundByAReadMayBeOlderThanMusicPressedSinceTheRoomWasSeenGoing() {
        assertThat(foundStopped(20, 10)).isEqualTo(RoomFacts.Last.MUSIC);
    }

    /** Tells these in turn, one a second from the first second, each with its place as its number. */
    private static RoomFacts after(RoomEvent... events) {
        Memory memory = Memory.empty();
        for (int i = 0; i < events.length; i++) {
            memory = tell(memory, told(i + 1, i + 1, events[i]), i + 1);
        }
        return memory.of(ROOM);
    }

    private static RoomEvent neverArrived(long load) {
        return new RoomEvent.Answered(load, null, false);
    }

    private static RoomEvent playing() {
        return report(RELAY, Doing.PLAYING);
    }

    @Test
    void aRestoreThatNeverArrivedIsNoTryAndUsesUpNoStop() {
        RoomEvent[] stopped = {new RoomEvent.Press(true, false, false), load(RoomEvent.By.PRESS, RELAY, false),
            new RoomEvent.Answered(2, Restore.Delivery.ANSWERED, false), report(RELAY, Doing.TRANSITIONING),
            report(RELAY, Doing.STOPPED), Rooms.read(RELAY, Doing.STOPPED)};
        RoomFacts before = after(stopped);
        assertThat(before.quickStop()).isTrue();

        List<RoomEvent> sent = new ArrayList<>(List.of(stopped));
        sent.add(load(RoomEvent.By.RESTORE, DIRECT, false));
        sent.add(neverArrived(7));
        RoomFacts now = after(sent.toArray(RoomEvent[]::new));

        assertThat(now.owed()).isEqualTo(before.owed());
        assertThat(now.wish()).isEqualTo(before.wish());
        assertThat(now.loads()).isEmpty();
    }

    @Test
    void aPlainPlayOrAnAlbumThatNeverArrivedLeavesTheDebt() {
        RoomEvent move = load(RoomEvent.By.MOVE, RELAY, false);
        Restore.Owed owed = after(move).owed();

        assertThat(after(move, plainPlay(RELAY), neverArrived(2)).owed()).isEqualTo(owed);
        assertThat(after(move, new RoomEvent.OtherPlayed(), neverArrived(2)).owed()).isEqualTo(owed);
    }

    @Test
    void onlyASendThatCertainlyNeverArrivedIsTakenOut() {
        RoomEvent move = load(RoomEvent.By.MOVE, RELAY, false);

        assertThat(after(move, new RoomEvent.OtherPlayed(), new RoomEvent.Answered(2, Restore.Delivery.UNSURE, false))
            .owed()).isNull();
        assertThat(after(move, new RoomEvent.OtherPlayed(), neverArrived(9)).owed()).isNull();
        assertThat(after(move, neverArrived(1)).owed()).isNull();
    }

    @Test
    void whatElseHappenedWhileItWasOutStands() {
        RoomFacts facts = after(playing(), load(RoomEvent.By.PRESS, DIRECT, true),
            new RoomEvent.Offline(Rooms.KEY, RELAY, Restore.Loaded.RELAY, Doing.PLAYING, seconds(3)), neverArrived(2));

        assertThat(facts.owed().cause()).isEqualTo(Restore.Cause.OUT_OF_REACH);
        assertThat(facts.owed().tries()).isZero();
    }

    @Test
    void aSendFoundNeverToHaveArrivedMoreThanThirtySecondsOnStandsAsSent() {
        Memory sent = tell(Memory.empty(), told(1, 1, load(RoomEvent.By.MOVE, RELAY, false)), 1);

        assertThat(tell(sent, told(2, 31, neverArrived(1)), 31).of(ROOM).owed()).isNull();
        assertThat(tell(sent, told(2, 32, neverArrived(1)), 32).of(ROOM).owed()).isNotNull();
    }

    /** Section 3 (O-7): a restore is the debt's that was open when its read began, though a late event remakes it. */
    @Test
    void aRestoreStillCountsWhenALateEventBecomesTheOneThatMadeItsDebt() {
        Memory memory = tell(Memory.empty(), told(10, 5, Rooms.judged(Restore.Cause.LISTENER_LOST, 5)), 5);
        memory = tell(memory, told(11, 10, new RoomEvent.LoadSent(RoomEvent.By.RESTORE, KEY, DIRECT, Loaded.DIRECT,
            RELAY, false, RoomFacts.NEVER, seconds(10))), 10);

        memory = tell(memory, told(9, 4, Rooms.judged(Restore.Cause.LISTENER_LOST, 4)), 11);

        assertThat(memory.of(ROOM).owed().tries()).isEqualTo(1);
    }

    /** Section 10: a leave holds for the debt it was decided on; earlier news that changes it undoes the leave. */
    @Test
    void aLeaveAndItsSilenceAreNothingOnceEarlierNewsHasChangedTheDebtItWasDecidedOn() {
        Memory memory = tell(Memory.empty(), told(10, 5, Rooms.judged(Restore.Cause.LISTENER_LOST, 5)), 5);
        Restore.Owed decidedOn = memory.of(ROOM).owed();
        memory = tell(memory, told(12, 20, RoomEvent.Left.of(Restore.Why.STOPPED_BY_PERSON, decidedOn,
            seconds(20))), 20);
        assertThat(memory.of(ROOM).owed()).isNull();
        assertThat(memory.of(ROOM).last()).isEqualTo(Last.SILENCE);

        memory = tell(memory, told(11, 8, lostWithSoundAt(5)), 21);

        assertThat(memory.of(ROOM).owed().cause()).isEqualTo(Restore.Cause.OUT_OF_REACH);
        assertThat(memory.of(ROOM).last()).isEqualTo(Last.NONE);
    }
}
