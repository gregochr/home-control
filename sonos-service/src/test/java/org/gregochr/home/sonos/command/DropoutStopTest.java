package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.listening;
import static org.gregochr.home.sonos.command.Rooms.nobody;
import static org.gregochr.home.sonos.command.Rooms.oldListener;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.seconds;
import static org.gregochr.home.sonos.command.Rooms.seen;

import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What a speaker back from out of reach says of a person's stop or pause. A stop in the first seconds may be undone
 * once for each spell, not for each opening: a second STOPPED after a fresh TRANSITIONING, or after our one restore,
 * is a person's.
 */
class DropoutStopTest {

    private static final String ROOM = "1";
    private static final String HEIR = "2";

    private long seq;
    private Memory memory = Memory.empty();

    private void tell(long second, RoomEvent what) {
        tell(ROOM, second, what);
    }

    private void tell(String room, long second, RoomEvent what) {
        memory = memory.tell(new Told(new Mark(++seq, seconds(second)), seq, room, what), seconds(second));
    }

    private void heir(long second, Doing doing) {
        tell(HEIR, second, report(DIRECT, doing));
        tell(HEIR, second, new RoomEvent.Seen(seen(DIRECT, doing), nobody(), RoomEvent.From.READ, RoomFacts.NEVER));
    }

    private Last heirs() {
        return memory.of(HEIR).last();
    }

    /** The second room is in the group of the first, which drops out of reach with it or without it. */
    private void paired(boolean bothDropOut) {
        memory = Memory.empty();
        tell(1, report(RELAY, Doing.PLAYING));
        tell(HEIR, 2, new RoomEvent.Joined(ROOM));
        tell(3, new RoomEvent.Press(true, false, false));
        long load = seq + 1;
        tell(3, new RoomEvent.LoadSent(RoomEvent.By.PRESS, KEY, DIRECT, Restore.Loaded.DIRECT, RELAY, true,
            seconds(3)));
        tell(3, new RoomEvent.Answered(load, Restore.Delivery.ANSWERED, false));
        tell(4, report(DIRECT, Doing.PLAYING));
        goesOutOfReach(10);
        if (bothDropOut) {
            tell(HEIR, 10, new RoomEvent.Offline(KEY, DIRECT, Restore.Loaded.DIRECT, Doing.PLAYING, seconds(9)));
        }
    }

    private void leads(long second) {
        tell(second, new RoomEvent.Regrouped(false));
        tell(HEIR, second, new RoomEvent.Regrouped(true));
    }

    private void inherits(long second) {
        tell(HEIR, second, new RoomEvent.Inherit(ROOM));
        tell(second + 1, new RoomEvent.Regrouped(true));
    }

    private Last last() {
        return memory.of(ROOM).last();
    }

    private void reads(long second, String address, Doing doing) {
        tell(second, new RoomEvent.Seen(seen(address, doing), nobody(), RoomEvent.From.READ, RoomFacts.NEVER));
    }

    /** Reported, and found so by the read that a report after a load of ours asks for. */
    private void stops(long second) {
        tell(second, report(DIRECT, Doing.STOPPED));
        reads(second, DIRECT, Doing.STOPPED);
    }

    private void opens(long second) {
        tell(second, report(DIRECT, Doing.TRANSITIONING));
        reads(second, DIRECT, Doing.TRANSITIONING);
    }

    /** A restore goes out, and is answered, or refused. */
    private void restores(long second, boolean refused) {
        long load = seq + 1;
        tell(second, new RoomEvent.LoadSent(RoomEvent.By.RESTORE, KEY, DIRECT, Restore.Loaded.DIRECT, "", false,
            RoomFacts.NEVER, seconds(second)));
        tell(second, new RoomEvent.Answered(load, Restore.Delivery.ANSWERED, refused));
    }

    private void goesOutOfReach(long second) {
        tell(second, new RoomEvent.Offline(KEY, DIRECT, Restore.Loaded.DIRECT, Doing.PLAYING, seconds(second - 1)));
    }

    @BeforeEach
    void playingThenOutOfReach() {
        tell(1, report(RELAY, Doing.PLAYING));
        tell(3, new RoomEvent.Press(true, false, false));
        long load = seq + 1;
        tell(3, new RoomEvent.LoadSent(RoomEvent.By.PRESS, KEY, DIRECT, Restore.Loaded.DIRECT, RELAY, true,
            seconds(3)));
        tell(3, new RoomEvent.Answered(load, Restore.Delivery.ANSWERED, false));
        tell(4, report(DIRECT, Doing.PLAYING));
        goesOutOfReach(10);
        assertThat(memory.of(ROOM).owed().cause()).isEqualTo(Restore.Cause.OUT_OF_REACH);
    }

    @Test
    void theFirstStopIsTheDropoutsOwnEvenToldTwice() {
        opens(20);
        stops(25);
        reads(26, DIRECT, Doing.STOPPED);

        assertThat(last()).isEqualTo(Last.MUSIC);
    }

    @Test
    void aSecondStopAfterAFreshOpeningIsAPersons() {
        opens(20);
        stops(25);
        opens(30);

        stops(35);

        assertThat(last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void soItIsAfterARestoreThatWasRefused() {
        opens(20);
        stops(25);
        restores(30, true);
        opens(32);

        stops(35);

        assertThat(last()).isEqualTo(Last.SILENCE);
    }

    /** Green before this rule: an answered restore ends every such exemption. */
    @Test
    void soItIsAfterOurOneRestore() {
        opens(20);
        stops(25);
        restores(30, false);
        opens(32);
        stops(35);

        assertThat(last()).isEqualTo(Last.SILENCE);
    }

    @Test
    void anotherSpellHasItsOwnFirstStop() {
        opens(20);
        stops(25);
        goesOutOfReach(40);
        opens(50);

        stops(55);

        assertThat(last()).isEqualTo(Last.MUSIC);
    }

    private void sendsWithoutAnAnswer(long second, String address, Restore.Loaded loaded) {
        long load = seq + 1;
        tell(second, new RoomEvent.LoadSent(RoomEvent.By.RESTORE, KEY, address, loaded, DIRECT, false,
            RoomFacts.NEVER, seconds(second)));
        tell(second, new RoomEvent.Answered(load, Restore.Delivery.UNSURE, false));
    }

    /** It may be our own call landing there, which stops what plays. */
    @Test
    void whileACallToWhereItStoppedMayStillLandTheStopStaysNobodys() {
        opens(20);
        stops(25);
        sendsWithoutAnAnswer(30, DIRECT, Restore.Loaded.DIRECT);
        opens(32);

        stops(35);

        assertThat(last()).isEqualTo(Last.MUSIC);
    }

    @Test
    void aCallToAnotherAddressThatMayStillLandExcusesNoSecondStop() {
        opens(20);
        stops(25);
        sendsWithoutAnAnswer(30, RELAY, Restore.Loaded.RELAY);
        opens(32);

        stops(35);

        assertThat(last()).isEqualTo(Last.SILENCE);
    }

    /** DS1: the heir's own speaker was never out of reach, so it has no dropout to excuse. */
    @Test
    void anHeirThatNeverDroppedOutIsStoppedByAPerson() {
        paired(false);
        leads(20);
        inherits(20);
        heir(24, Doing.TRANSITIONING);

        heir(28, Doing.STOPPED);

        assertThat(heirs()).isEqualTo(Last.SILENCE);
    }

    @Test
    void anHeirThatDroppedOutItselfHasItsFirstStopExcused() {
        paired(true);
        leads(20);
        inherits(20);
        heir(24, Doing.TRANSITIONING);

        heir(28, Doing.STOPPED);

        assertThat(heirs()).isEqualTo(Last.MUSIC);
    }

    /** DS2: seen PLAYING as a member since its spell, it was seen moving. */
    @Test
    void aMemberSeenPlayingSinceItsSpellIsStoppedByAPersonOnceItLeads() {
        paired(true);
        heir(15, Doing.PLAYING);
        leads(20);
        inherits(20);

        heir(30, Doing.STOPPED);

        assertThat(heirs()).isEqualTo(Last.SILENCE);
    }

    @Test
    void soIsOneSeenPlayingBetweenLeadingAndTakingTheDebtOver() {
        paired(true);
        leads(20);
        heir(21, Doing.PLAYING);
        inherits(22);

        heir(30, Doing.STOPPED);

        assertThat(heirs()).isEqualTo(Last.SILENCE);
    }

    @Test
    void soItIsWhereItComesToLeadWithNoDebtHandedToIt() {
        paired(true);
        heir(15, Doing.PLAYING);
        leads(20);

        heir(30, Doing.STOPPED);

        assertThat(heirs()).isEqualTo(Last.SILENCE);
    }

    /** As section 4 has it: a new leader's first word is a state. */
    @Test
    void aMemberNotSeenPlayingSinceItsSpellSaysAStateWhenItFirstLeads() {
        paired(true);
        leads(20);
        inherits(20);

        heir(30, Doing.STOPPED);

        assertThat(heirs()).isEqualTo(Last.MUSIC);
    }

    /**
     * Section 25.1: the member never dropped out itself, so "since the spell" is since the leader's debt was made. Seen
     * playing since then, it was seen moving: its first word as leader that stops or pauses it is a person's.
     */
    @Test
    void aMemberWithNoSpellOfItsOwnSeenPlayingSinceTheDebtIsStoppedOrPausedByAPerson() {
        for (Doing quiet : new Doing[] {Doing.STOPPED, Doing.PAUSED}) {
            paired(false);
            heir(15, Doing.PLAYING);
            leads(20);
            inherits(20);

            heir(30, quiet);

            assertThat(heirs()).as(quiet.name()).isEqualTo(Last.SILENCE);
        }
    }

    @Test
    void soIsOneWithASpellOfItsOwnPausedAfterPlaying() {
        paired(true);
        heir(15, Doing.PLAYING);
        leads(20);
        inherits(20);

        heir(30, Doing.PAUSED);

        assertThat(heirs()).isEqualTo(Last.SILENCE);
    }

    @Test
    void oneNotSeenPlayingSinceTheDebtSaysAStateWhenItFirstLeadsPausedOrStopped() {
        for (Doing quiet : new Doing[] {Doing.STOPPED, Doing.PAUSED}) {
            paired(false);
            leads(20);
            inherits(20);

            heir(30, quiet);

            assertThat(heirs()).as(quiet.name()).isEqualTo(Last.MUSIC);
        }
    }

    /** A new subscription's first report is a state whatever was seen before it. */
    @Test
    void aNewSubscriptionsFirstPausedIsAStateForANewLeaderToo() {
        paired(false);
        heir(15, Doing.PLAYING);
        leads(20);
        inherits(20);

        tell(HEIR, 30, new RoomEvent.Seen(seen(DIRECT, Doing.PAUSED), nobody(), RoomEvent.From.REPORT, seconds(29)));

        assertThat(heirs()).isEqualTo(Last.MUSIC);
    }

    /** DS3: what the leader used up, the heir has used up too. */
    @Test
    void anHeirTakesOverThatTheStopWasUsedUp() {
        paired(true);
        opens(20);
        stops(22);
        leads(24);
        inherits(24);
        heir(26, Doing.TRANSITIONING);

        heir(28, Doing.STOPPED);

        assertThat(heirs()).isEqualTo(Last.SILENCE);
    }

    /** A dead connection's buffer may still be taking audio: it shows no movement, so a pause is a state. */
    @Test
    void backPausedWithAudioOnlyToAConnectionOlderThanTheSpellIsAState() {
        tell(20, new RoomEvent.Seen(seen(DIRECT, Doing.PAUSED), oldListener(), RoomEvent.From.READ, RoomFacts.NEVER));

        assertThat(last()).isEqualTo(Last.MUSIC);
    }

    @Test
    void backPausedAfterAudioReachedAListenerConnectedSinceIsAPersons() {
        tell(20, new RoomEvent.Seen(seen(DIRECT, Doing.PAUSED), listening(), RoomEvent.From.READ, RoomFacts.NEVER));

        assertThat(last()).isEqualTo(Last.SILENCE);
    }

    /** What a shutdown knows as the last sound may be audio written into the dead connection. */
    @Test
    void backPausedAsTheServiceShutsIsStillAState() {
        tell(20, report(RELAY, Doing.STOPPED));
        tell(22, new RoomEvent.Closing(KEY, DIRECT, Restore.Loaded.DIRECT, seconds(14)));

        reads(23, DIRECT, Doing.PAUSED);

        assertThat(last()).isEqualTo(Last.MUSIC);
    }

    @Test
    void afterItMovedSinceTheSpellAShutdownsSoundIsMovement() {
        tell(20, report(DIRECT, Doing.TRANSITIONING));
        tell(22, new RoomEvent.Closing(KEY, DIRECT, Restore.Loaded.DIRECT, seconds(21)));

        reads(23, DIRECT, Doing.PAUSED);

        assertThat(last()).isEqualTo(Last.SILENCE);
    }

    /**
     * The owner's rule: a stop after the music was seen playing is never undone. Green before the rule above, as that
     * PLAYING pays the debt; it fails where it does not.
     */
    @Test
    void aStopAfterItWasSeenPlayingAgainIsAPersons() {
        tell(20, report(DIRECT, Doing.PLAYING));

        stops(30);

        assertThat(last()).isEqualTo(Last.SILENCE);
    }
}
