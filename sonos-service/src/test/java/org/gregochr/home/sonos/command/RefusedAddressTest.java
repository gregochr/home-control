package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.seconds;

import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.junit.jupiter.api.Test;

/** Version 3, section 3: a load that replaced nothing. */
class RefusedAddressTest {

    private static final String ROOM = "1";

    private static Memory tell(Memory memory, long seq, long second, long number, RoomEvent what) {
        return memory.tell(new Told(new Mark(seq, seconds(second)), number, ROOM, what), seconds(second));
    }

    /** Holding the relay's address, stopped; then a load for the station's own, answered so at this second. */
    private static Memory refusedAt(long second, boolean theAddressItself) {
        Memory memory = tell(Memory.empty(), 1, 1, 1, report(RELAY, Doing.TRANSITIONING));
        memory = tell(memory, 2, 2, 2, new RoomEvent.LoadSent(RoomEvent.By.PRESS, KEY, DIRECT, Loaded.DIRECT,
            RELAY, false, seconds(2)));
        memory = tell(memory, 3, 3, 3, report(RELAY, Doing.STOPPED));
        return tell(memory, 4, second, 2,
            new RoomEvent.Answered(2, Restore.Delivery.ANSWERED, true, theAddressItself));
    }

    /** Section 3: the speaker refused the address, so it holds what it held, and nothing of that is old news. */
    @Test
    void aLoadWhoseAddressWasRefusedReplacedNothingAndStartsNoDoubt() {
        RoomFacts facts = refusedAt(32, true).of(ROOM);

        assertThat(facts.news()).isEqualTo(News.none());
        assertThat(facts.said()).as("the report held back since counts, by its own time").isEqualTo(Doing.STOPPED);
        assertThat(facts.stoppedAt()).isEqualTo(seconds(3));
    }

    @Test
    void oneRefusedOnlyAtItsPlayHasChangedTheAddressAndTheDoubtStands() {
        RoomFacts facts = refusedAt(4, false).of(ROOM);

        assertThat(facts.news().load()).isEqualTo(DIRECT);
        assertThat(facts.said()).isEqualTo(Doing.TRANSITIONING);
    }

    /** It is still a load of ours: the press's debt is there. */
    @Test
    void aRefusedAddressLeavesTheDebtTheLoadMade() {
        assertThat(refusedAt(4, true).of(ROOM).owed().load()).isEqualTo(2);
    }

    /** As with a send that never arrived: known later than this, the send may be folded away already. */
    @Test
    void anAddressFoundRefusedMoreThanThirtySecondsOnLeavesTheDoubtAsItWas() {
        assertThat(refusedAt(33, true).of(ROOM).news().load()).isEqualTo(DIRECT);
    }

    /** A debt for the relay's address; then a restore for the station's own, refused at the address or at its Play. */
    private static Restore.Owed afterARefusedRestore(boolean theAddressItself) {
        Memory memory = tell(Memory.empty(), 1, 1, 1, Rooms.judged(Restore.Cause.LISTENER_LOST, 1));
        memory = tell(memory, 2, 2, 2, new RoomEvent.LoadSent(RoomEvent.By.RESTORE, KEY, DIRECT, Loaded.DIRECT,
            RELAY, false, RoomFacts.NEVER, seconds(2)));
        memory = tell(memory, 3, 3, 2,
            new RoomEvent.Answered(2, Restore.Delivery.ANSWERED, true, theAddressItself));
        return memory.of(ROOM).owed();
    }

    /** Section 3: a refused restore changes nothing. It was a try, and the next is due at once. */
    @Test
    void aRestoreRefusedAtTheAddressLeavesTheDebtsAddressAsItWas() {
        Restore.Owed owed = afterARefusedRestore(true);

        assertThat(owed.address()).isEqualTo(RELAY);
        assertThat(owed.loaded()).isEqualTo(Loaded.RELAY);
        assertThat(owed.delivery()).isEqualTo(Restore.Delivery.ANSWERED);
        assertThat(owed.replaced()).isNull();
        assertThat(owed.tries()).isEqualTo(1);
        assertThat(owed.due()).isEqualTo(seconds(3));
        assertThat(owed.restored()).isFalse();
    }

    @Test
    void oneRefusedAtItsPlayHasChangedTheAddress() {
        Restore.Owed owed = afterARefusedRestore(false);

        assertThat(owed.address()).isEqualTo(DIRECT);
        assertThat(owed.loaded()).isEqualTo(Loaded.DIRECT);
        assertThat(owed.restored()).isFalse();
    }
}
