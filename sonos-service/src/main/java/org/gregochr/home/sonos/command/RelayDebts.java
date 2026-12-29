package org.gregochr.home.sonos.command;

import java.net.InetAddress;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.RelayUris;

/** How a room comes to be owed its music, and what is asked about its group when it does. */
final class RelayDebts {

    private final RelayRooms rooms;
    private final RelayDirectory directory;
    private final CommandCounts counts;
    private final LongSupplier ticker;

    RelayDebts(RelayRooms rooms, RelayDirectory directory, CommandCounts counts, LongSupplier ticker) {
        this.rooms = rooms;
        this.directory = directory;
        this.counts = counts;
        this.ticker = ticker;
    }

    /**
     * A load that should play is going out, or a Play of the relay's address has: the room is owed its music until
     * audio is seen to reach it, a person silences it, or the debt is too old. The only place a debt is made.
     *
     * @param collected whether this is a debt's own try, which keeps the debt's age and counts
     * @return told if the load certainly never reached the speaker: no load went out
     */
    RelayGate.Undelivered arm(PlayerId coordinator, RelayKey key, Mark load, boolean collected) {
        RelayRoom room = rooms.of(coordinator);
        RelayRoom.Owed open = room.owed;
        Set<PlayerId> group = groupOf(coordinator);
        // The players a debt of this station's has known stay known: one of them may yet take the stream over.
        boolean same = open != null && open.key().equals(key);
        Set<PlayerId> known = new HashSet<>(group);
        if (same) {
            known.addAll(open.standing().known());
        }
        RelayRoom.Owed armed = collected && same
            ? new RelayRoom.Owed(key, new RecoveryGate.Cause(load, false, open.cause().made()), open.tries() + 1,
                open.standing())
            : new RelayRoom.Owed(key, new RecoveryGate.Cause(load, false, load.at()), 0,
                new RelayRoom.Standing(group, Set.copyOf(known), null, false, false));
        room.arm(armed);
        return missing -> room.undelivered(armed.cause(), open, missing, silencedSince(coordinator, load));
    }

    /**
     * The speaker was lost to us while it played: the room is owed its music from then, through {@link #arm}. A debt
     * already open keeps its age and tries.
     *
     * @param address what it was known to hold
     * @param at when it was lost
     * @param unspoken whether nothing it says until it speaks again is of now
     */
    void lost(PlayerId coordinator, RelayKey key, String address, Mark at, boolean unspoken) {
        RelayRoom room = rooms.of(coordinator);
        RelayRoom.Owed open = room.owed;
        if (open != null) {
            if (unspoken) {
                RelayRoom.Spell was = open.spell();
                room.swapOwed(open, open.spell(open.cause(),
                    new RelayRoom.Spell(was == null ? null : was.address(), true, false)));
            }
            return;
        }
        arm(coordinator, key, at, false);
        RelayRoom.Owed armed = room.owed;
        room.swapOwed(armed, armed.spell(armed.cause(), new RelayRoom.Spell(address, unspoken, !unspoken)));
    }

    /** The first word of a speaker lost to us: the load's 10 s, and what counts as heard, run from now. */
    void spoke(PlayerId coordinator) {
        RelayRoom room = rooms.of(coordinator);
        RelayRoom.Owed owed = room.owed;
        if (owed != null && owed.spell() != null && owed.spell().unspoken()) {
            Mark now = counts.mark();
            room.swapOwed(owed, owed.spell(new RecoveryGate.Cause(now, false, owed.cause().made()),
                new RelayRoom.Spell(owed.spell().address(), false, false)));
        }
    }

    /** Whether silence has been asked or seen of the room since the mark: it wins over anything owed before. */
    private boolean silencedSince(PlayerId coordinator, Mark since) {
        return counts.intent(coordinator).map(Intents.Held::last)
            .filter(last -> last.wants() == Intents.Wants.SILENCE && last.at().seq() > since.seq()).isPresent();
    }

    /**
     * Clears the debt if its load is seen to have reached the speaker: it has been paused on that load's address since,
     * or has played it since and, on a relay address, a listener that may be the room's has been sent audio. On the
     * station's own address its word is all there is. Something else playing or paused there says nothing of the load.
     */
    boolean paid(PlayerId coordinator, Predicate<InetAddress> speakers, Stream<RelayStation> stations) {
        RelayRoom room = rooms.of(coordinator);
        RelayRoom.Owed owed = room.owed;
        if (owed == null) {
            return false;
        }
        if (owed.spell() != null && owed.spell().unspoken()) {
            return false;
        }
        Mark load = owed.cause().since();
        // A load is heard by a listener that connected for it; after a spell, by any that audio has gone to since.
        boolean fresh = owed.spell() == null;
        boolean heard = room.speaker.pausedSince(load).filter(address -> of(owed.key(), address)).isPresent()
            || room.speaker.playedSince(load).filter(address -> of(owed.key(), address))
                .filter(address -> RelayUris.key(address).isEmpty()
                    || stations.anyMatch(station -> station.tookSince(speakers, load.at(), fresh)))
                .isPresent();
        if (heard) {
            room.swapOwed(owed, null);
        }
        return heard;
    }

    /** Whether the address is the key's: its relay address, or its station's own, taken to be if that is unknown. */
    private boolean of(RelayKey key, String address) {
        return RelayUris.key(address).map(key::equals).orElseGet(() -> directory.copyHeld(key)
            .map(held -> RelayUris.sameMedia(held.favourite().uri(), address)).orElse(true));
    }

    /** Clears the debt on what the speaker's own word is enough for, with no listener to ask about. */
    void heard(PlayerId coordinator) {
        paid(coordinator, address -> false, Stream.empty());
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
