package org.gregochr.home.sonos.command;

import java.util.List;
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
            new RecoveryGate.Cause(relay.counts.mark(), false, relay.rig.time.ticker().getAsLong()), tries,
            new RelayRoom.Standing(Set.of(), Set.of(), null, false, false));
    }

    /** The room is owed its music from now. */
    static void owe(RelayRig relay, PlayerId player, RelayKey key) {
        relay.plays.debts().owe(player, key,
            new RecoveryGate.Cause(relay.plays.mark(), false, relay.rig.time.ticker().getAsLong()), 0,
            Set.of(player));
    }

    /** A pause arrives for the room. */
    static void silencing(CommandCounts counts, PlayerId player) {
        counts.press(List.of(player), () -> Intents.Wants.SILENCE);
    }
}
