package org.gregochr.home.sonos.command;

import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.RelayUris;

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

    /**
     * A load that should play is going out, or a Play of the relay's address has: the room is owed its music until
     * audio is seen to reach it, a person silences it, or the debt is too old. The only place a debt is made.
     *
     * @param collected whether this is a debt's own try, which keeps the debt's age and counts
     */
    void arm(PlayerId coordinator, RelayKey key, Mark load, boolean collected) {
        RelayRoom room = rooms.of(coordinator);
        RelayRoom.Owed open = room.owed;
        Set<PlayerId> group = groupOf(coordinator);
        if (collected && open != null && open.key().equals(key)) {
            room.swapOwed(open, new RelayRoom.Owed(key, new RecoveryGate.Cause(load, false, open.cause().made()),
                open.tries() + 1, open.standing()));
        } else {
            room.arm(new RelayRoom.Owed(key, new RecoveryGate.Cause(load, false, load.at()), 0,
                new RelayRoom.Standing(group, group, null, false, false)));
        }
    }

    /**
     * Clears the debt if audio is seen to reach its load: the speaker has said it plays since then, and on the relay's
     * address a listener that may be the room's has been sent audio. On the station's own address its word is all
     * there is.
     */
    boolean paid(PlayerId coordinator, RoomSpeakers speakers, Stream<RelayStation> stations) {
        RelayRoom room = rooms.of(coordinator);
        RelayRoom.Owed owed = room.owed;
        if (owed == null || !room.speaker.playedSince(owed.cause().since())) {
            return false;
        }
        long since = owed.cause().since().at();
        boolean heard = RelayUris.key(room.media).isEmpty()
            || stations.anyMatch(station -> station.tookSince(speakers::mayBe, since));
        if (heard) {
            room.swapOwed(owed, null);
        }
        return heard;
    }

    /** Hands a debt to the player that has taken its room over. */
    void owe(PlayerId coordinator, RelayKey key, RecoveryGate.Cause cause, int tries, Set<PlayerId> group) {
        rooms.of(coordinator).owe(new RelayRoom.Owed(key, cause, tries,
            new RelayRoom.Standing(group, group, null, false, false)), counts.quietedAt(coordinator));
    }

    BooleanSupplier unchanged(PlayerId coordinator) {
        return counts.unchanged(coordinator);
    }

    /** The players of the group now, or none if the player is in no known group. */
    Set<PlayerId> groupOf(PlayerId coordinator) {
        return counts.groupOf(coordinator);
    }
}
