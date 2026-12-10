package org.gregochr.home.platform.core.command;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.state.ResourceState;

/**
 * An {@link AvailabilityCheck} that reads a resource's cached reported {@code online} (PLAN 3.4): a resource is
 * offline unless its reported state carries {@code online: true}, so one that has not reported yet, has gone or
 * reports a state without {@code online} is offline. It reads cached state only: no device call, no lock.
 */
public final class ReportedOnlineAvailability implements AvailabilityCheck {

    @Override
    public boolean offline(ResourceId resource, ResourceState cached) {
        return !(cached.reported() instanceof ReportsOnline reported) || !reported.online();
    }
}
