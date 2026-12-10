package org.gregochr.home.sonos.room;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.AvailabilityCheck;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.state.ResourceState;

/**
 * Tells the platform a room is offline from its last reported state alone: no device call, no lock. It reads the
 * reported {@code online}, which already folds in {@code apiDisabled}, so the 503 and the state share one source.
 */
public final class SonosAvailability implements AvailabilityCheck {

    @Override
    public boolean offline(ResourceId resource, ResourceState cached) {
        return !(cached.reported() instanceof ReportsOnline reported) || !reported.online();
    }
}
