package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.load;
import static org.gregochr.home.sonos.command.Rooms.seconds;

import org.junit.jupiter.api.Test;

/** A hand-over says itself that the heir leads; a change of group counts by when it was stamped. */
class HandOverTest {

    private static Told told(long seq, long second, RoomEvent what) {
        return new Told(new Mark(seq, seconds(second)), seq, "1", what);
    }

    private static Memory tell(Memory memory, Told told, long now) {
        return memory.tell(told, seconds(now));
    }

    /** Room 2 is a member, and a load to room 1 is owed to it since a hand-over at second 3. */
    private static Memory handedToAMember() {
        Memory memory = tell(Memory.empty(), told(1, 1, load(RoomEvent.By.MOVE, RELAY, false)), 1);
        memory = tell(memory, new Told(new Mark(2, seconds(2)), 2, "2", new RoomEvent.Regrouped(false)), 2);
        return tell(memory, new Told(new Mark(3, seconds(3)), 3, "2", new RoomEvent.Inherit("1")), 3);
    }

    @Test
    void theHandOverItselfSaysThatTheHeirLeads() {
        assertThat(handedToAMember().of("2").leads()).isTrue();
    }

    @Test
    void aChangeOfGroupStampedBeforeTheHandOverChangesNothingInItHoweverLateItIsTold() {
        Memory memory = tell(Memory.empty(), told(1, 1, load(RoomEvent.By.MOVE, RELAY, false)), 1);
        memory = tell(memory, new Told(new Mark(3, seconds(3)), 3, "2", new RoomEvent.Inherit("1")), 3);
        memory = tell(memory, new Told(new Mark(2, seconds(2)), 2, "2", new RoomEvent.Regrouped(false)), 4);

        assertThat(memory.of("2").leads()).isTrue();
    }

    @Test
    void aChangeOfGroupStampedAfterTheHandOverCounts() {
        Memory memory = tell(handedToAMember(), new Told(new Mark(4, seconds(4)), 4, "2",
            new RoomEvent.Regrouped(false)), 4);

        assertThat(memory.of("2").leads()).isFalse();
        assertThat(memory.of("2").owed()).isNotNull();
    }
}
