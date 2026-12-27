package org.gregochr.home.sonos.command;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.RelayKey;

/** The relay's record of each coordinator. */
final class RelayRooms {

    private final LongSupplier ticker;
    private final Map<PlayerId, RelayRoom> rooms = new ConcurrentHashMap<>();

    RelayRooms(LongSupplier ticker) {
        this.ticker = ticker;
    }

    RelayRoom of(PlayerId coordinator) {
        return rooms.computeIfAbsent(coordinator, key -> new RelayRoom(ticker));
    }

    /** The names rooms are on, or were given and may still be starting. */
    Set<RelayKey> namesInUse() {
        return rooms.values().stream().flatMap(room -> room.namesInUse().stream()).collect(Collectors.toSet());
    }

    /** The names that are another coordinator's now ({@link RelayRoom#namesNow}). */
    Set<RelayKey> namesNowBeside(PlayerId coordinator) {
        return rooms.entrySet().stream().filter(entry -> !entry.getKey().equals(coordinator))
            .flatMap(entry -> entry.getValue().namesNow().stream()).collect(Collectors.toSet());
    }

    Map<PlayerId, RelayRoom> all() {
        return Map.copyOf(rooms);
    }
}
