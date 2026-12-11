package org.gregochr.home.admin.read;

import java.util.List;
import java.util.Objects;

/**
 * Everything {@code GET /v1/state} of sonos-service holds that the app reads.
 *
 * @param home the household's status resource, or {@link SonosHome#UNKNOWN}
 * @param rooms every room, in the order the state listed them
 */
public record SonosState(SonosHome home, List<SonosRoom> rooms) {

    /**
     * Copies the rooms.
     *
     * @throws NullPointerException if a part is null
     */
    public SonosState {
        rooms = List.copyOf(rooms);
        Objects.requireNonNull(home, "home");
    }
}
