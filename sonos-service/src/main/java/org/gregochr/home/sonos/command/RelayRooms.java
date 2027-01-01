package org.gregochr.home.sonos.command;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The relay's record of each coordinator. */
final class RelayRooms {

    private static final Logger LOG = LoggerFactory.getLogger(RelayPlays.class);

    /** Closed by shutdown before any more relay addresses are sent. */
    final SendGate gate = new SendGate();

    /** The most plays whose one undone stop is remembered. */
    private static final int UNDONE = 64;

    /** For each play, by number, the stop that was undone: a play has one, on whichever player it is by then. */
    private final Map<Long, Long> undone = new ConcurrentSkipListMap<>();
    private final LongSupplier ticker;
    private final Map<PlayerId, RelayRoom> rooms = new ConcurrentHashMap<>();

    /** What speakers are seen to do, on its way into the record of intents. */
    final RelayNotes notes;

    RelayRooms(LongSupplier ticker, CommandCounts counts, RelayDirectory directory) {
        this.ticker = ticker;
        this.notes = new RelayNotes(this, counts, directory);
    }

    RelayRoom of(PlayerId coordinator) {
        return rooms.computeIfAbsent(coordinator, key -> new RelayRoom(ticker));
    }

    /** Whether the stop may be undone: the play has had none, or it is that one, tried again. */
    boolean mayUndo(long play, long stop) {
        Long had = undone.get(play);
        return had == null || had == stop;
    }

    void undone(long play, long stop) {
        undone.putIfAbsent(play, stop);
        while (undone.size() > UNDONE) {
            undone.remove(undone.keySet().iterator().next());
        }
    }

    /** Warns when a miss is the one that makes the relay unreachable. */
    void missed(boolean unreachable) {
        if (unreachable) {
            LOG.warn("No speaker can connect to the relay (is its port open in the firewall?): radio plays directly "
                + "for an hour");
        }
    }

    /** The names rooms are on, or were given and may still be starting. */
    Set<RelayKey> namesInUse() {
        return rooms.values().stream().flatMap(room -> room.namesInUse().stream()).collect(Collectors.toSet());
    }

    Map<PlayerId, RelayRoom> all() {
        return Map.copyOf(rooms);
    }
}
