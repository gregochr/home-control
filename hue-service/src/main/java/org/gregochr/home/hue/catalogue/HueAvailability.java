package org.gregochr.home.hue.catalogue;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.AvailabilityCheck;
import org.gregochr.home.platform.core.state.ResourceState;

/**
 * Tells the queues that the bridge is known to be offline, so a command gets 503 at enqueue (STEP-3,
 * "{@code AvailabilityCheck}"). That includes before the event stream has first caught up and a catalogue exists.
 * It reads only the service's volatile flags: no bridge call, no lock.
 */
public final class HueAvailability implements AvailabilityCheck {

    private final CatalogueService service;

    /**
     * Creates the check.
     *
     * @param service the service that knows whether the bridge is online
     */
    public HueAvailability(CatalogueService service) {
        this.service = service;
    }

    @Override
    public boolean offline(ResourceId resource, ResourceState cached) {
        return !service.ready();
    }
}
