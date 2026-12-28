package org.gregochr.home.sonos.command;

import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.RelayKey;

/** How a room comes to be owed its music, and what is asked about its group when it does. */
final class RelayDebts {

    private final RelayRooms rooms;
    private final CommandCounts counts;
    private final LongSupplier ticker;

    RelayDebts(RelayRooms rooms, CommandCounts counts, LongSupplier ticker) {
        this.rooms = rooms;
        this.counts = counts;
        this.ticker = ticker;
    }

    /** The room is owed its music, for what {@code since} stamps. */
    void owe(PlayerId coordinator, RelayKey key, Mark since, Set<PlayerId> group) {
        owe(coordinator, key, new RecoveryGate.Cause(since, true,
            counts.sounded(coordinator, 0).filter(asked -> asked.seq() < since.seq()).orElse(since),
            ticker.getAsLong()), 0, group);
    }

    /** As {@link #owe}, for a debt that another room takes over: its cause and tries go with it. */
    void owe(PlayerId coordinator, RelayKey key, RecoveryGate.Cause cause, int tries, Set<PlayerId> group) {
        long told = counts.silenced(coordinator).map(Mark::seq).orElse(0L);
        rooms.of(coordinator).owe(new RelayRoom.Owed(key, cause, tries,
            new RelayRoom.Standing(group, group, null, false, false)), told);
    }

    /** A claim on the group as it is now. */
    BooleanSupplier unchanged(PlayerId coordinator) {
        return counts.unchanged(coordinator);
    }

    /** The players of the group now, or none if the player is in no known group. */
    Set<PlayerId> groupOf(PlayerId coordinator) {
        return counts.groupOf(coordinator);
    }
}
