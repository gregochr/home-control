package org.gregochr.home.thermostat.config;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.thermostat.device.DeviceListener;
import org.gregochr.home.thermostat.device.ZoneReading;
import org.gregochr.home.thermostat.zone.ThermostatKinds;

/** Puts what the device does by itself into the platform: reports through the queues, occurrences to the store. */
final class DeviceReporter implements DeviceListener {

    /** The data of a {@code boost-ended} occurrence. */
    record BoostEnded(String event) {
        BoostEnded() {
            this("boost-ended");
        }
    }

    private final CommandQueues queues;
    private final StateStore store;

    DeviceReporter(CommandQueues queues, StateStore store) {
        this.queues = queues;
        this.store = store;
    }

    @Override
    public void changed(String zone, ZoneReading reading) {
        queues.updateReported(ThermostatKinds.zone(ResourceKey.of(zone)), reading);
    }

    @Override
    public void boostEnded(String zone) {
        store.publishOccurrence(ThermostatKinds.zone(ResourceKey.of(zone)), new BoostEnded());
    }
}
