package org.gregochr.home.platform.core.command;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.ResourceState;

/**
 * Tells whether a device is already known to be offline, so enqueue can answer 503 at once. It runs <strong>before
 * the queue lock is taken</strong> and must read cached state only: no device call, no blocking.
 */
@FunctionalInterface
public interface AvailabilityCheck {

    /**
     * Checks a resource.
     *
     * @param resource the resource a command is addressed to
     * @param cached its state in the store
     * @return true if the device is known to be offline
     */
    boolean offline(ResourceId resource, ResourceState cached);
}
