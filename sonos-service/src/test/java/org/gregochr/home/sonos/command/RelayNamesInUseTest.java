package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.room.RelayKey;
import org.junit.jupiter.api.Test;

/** The names a room keeps from being forgotten: all it is on, or was given and may still be starting. */
class RelayNamesInUseTest {

    private static RelayKey name(int number) {
        return new RelayKey("111111111111111" + number, "222222222222222" + number);
    }

    @Test
    void everyNameTheRoomIsOnOrMayStillBeStartingIsInUse() {
        AtomicLong nanos = new AtomicLong();
        RelayRoom room = new RelayRoom(nanos::get);
        assertThat(room.namesInUse()).isEmpty();

        room.sending(name(1));
        room.media = "x-rincon-mp3radio://127.0.0.1:8791/radio/" + name(2).favouriteId() + "-" + name(2).version();
        room.give(name(3), null);
        room.check = new RelayRoom.Check(name(4), null, 0, new Mark(0, 0), Deadline.after(nanos::get, RelayRoom.WINDOW),
            Set.of(), false, false);
        room.owe(new RelayRoom.Owed(name(5), new RecoveryGate.Cause(new Mark(0, 0), true, null, 0), 0,
            new RelayRoom.Standing(Set.of(), Set.of(), null, false, false)), 0);

        assertThat(room.namesInUse()).containsExactlyInAnyOrder(name(1), name(2), name(3), name(4), name(5));
    }
}
