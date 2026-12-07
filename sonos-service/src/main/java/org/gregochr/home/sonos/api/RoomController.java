package org.gregochr.home.sonos.api;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.sonos.room.RoomLookup;
import org.gregochr.home.sonos.room.SonosKinds;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /v1/rooms/{room}}: one room's state, in the shape {@code GET /v1/state} gives it. */
@RestController
public class RoomController {

    private final RoomLookup rooms;
    private final StateStore store;

    /**
     * Creates the controller.
     *
     * @param rooms finds a room by key
     * @param store the service's state store
     */
    public RoomController(RoomLookup rooms, StateStore store) {
        this.rooms = rooms;
        this.store = store;
    }

    /**
     * Returns a room's state.
     *
     * @param room the room's key
     * @return its reported and desired state
     * @throws org.gregochr.home.platform.core.problem.CommandRejectedException 404 {@code unknown-resource} for a
     *     key that matches no room, or a room that has left the household
     */
    @GetMapping("/v1/rooms/{room}")
    public EventCodec.StateWire room(@PathVariable String room) {
        return EventCodec.StateWire.of(store.get(SonosKinds.room(rooms.find(room).key())));
    }
}
