package org.gregochr.home.sonos.command;

import java.util.Set;

import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.RelayKey;

/** Debts as a test sets them up. */
final class Debts {

    private Debts() {
    }

    /** A debt made now, of which its room has been told nothing since. */
    static RelayRoom.Owed debt(RelayRig relay, RelayKey key, int tries) {
        return new RelayRoom.Owed(key,
            new RecoveryGate.Cause(relay.counts.mark(), true, false, relay.rig.time.ticker().getAsLong()), tries,
            new RelayRoom.Standing(Set.of(), Set.of(), null, false, false));
    }

    /** The room is owed its music from now. */
    static void owe(RelayRig relay, PlayerId player, RelayKey key) {
        relay.plays.debts().owe(player, key, relay.plays.mark(), false, Set.of(player));
    }
}
