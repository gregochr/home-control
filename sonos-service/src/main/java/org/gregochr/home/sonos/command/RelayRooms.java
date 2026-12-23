package org.gregochr.home.sonos.command;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import org.gregochr.home.sonos.device.PlayerId;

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

    Map<PlayerId, RelayRoom> all() {
        return Map.copyOf(rooms);
    }
}
