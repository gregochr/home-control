package org.gregochr.home.sonos.room;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.AvailabilityCheck;
import org.gregochr.home.platform.core.state.ResourceState;

/** Tells the platform a room is offline from its last reported state alone: no device call, no lock. */
public final class SonosAvailability implements AvailabilityCheck {

    @Override
    public boolean offline(ResourceId resource, ResourceState cached) {
        return !(cached.reported() instanceof RoomState room) || !room.online();
    }
}
