package org.gregochr.home.sonos.command;

import java.util.List;
import java.util.Set;

import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.RelayKey;

/** Debts as a test sets them up. */
final class Debts {

    private Debts() {
    }

    /** A debt whose load has had the time it is given to be heard, of which its room has been told nothing since. */
    static RelayRoom.Owed debt(RelayRig relay, RelayKey key, int tries) {
        Mark mark = relay.counts.mark();
        Mark load = new Mark(mark.seq(), mark.at() - RelayCollector.TRY_WAITS.get(tries).toNanos());
        return new RelayRoom.Owed(key,
            new RecoveryGate.Cause(load, false, relay.rig.time.ticker().getAsLong()), tries,
            new RelayRoom.Standing(Set.of(), Set.of(), null, false, false));
    }

    /** The room is owed its music from now, for a load that has had its time. */
    static void owe(RelayRig relay, PlayerId player, RelayKey key) {
        RelayRoom.Owed debt = debt(relay, key, 0);
        relay.plays.debts().owe(player, key, debt.cause(), 0, Set.of(player));
    }

    /** A pause arrives for the room, and is seen to have taken: a silence that reached it. */
    static void silencing(CommandCounts counts, PlayerId player) {
        counts.press(List.of(player), () -> Intents.Wants.SILENCE);
        counts.appStopped(player, counts.mark());
    }
}
