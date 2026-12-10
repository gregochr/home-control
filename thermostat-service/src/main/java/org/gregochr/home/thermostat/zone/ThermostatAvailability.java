package org.gregochr.home.thermostat.zone;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.AvailabilityCheck;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.thermostat.device.ThermostatDevice;

/** Tells the queues that the thermostat is known to be offline, so a command gets 503 at enqueue. */
public final class ThermostatAvailability implements AvailabilityCheck {

    private final ThermostatDevice device;

    /**
     * Creates the check.
     *
     * @param device the device
     */
    public ThermostatAvailability(ThermostatDevice device) {
        this.device = device;
    }

    @Override
    public boolean offline(ResourceId resource, ResourceState cached) {
        return !device.online();
    }
}
