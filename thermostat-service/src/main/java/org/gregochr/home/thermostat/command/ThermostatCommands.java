package org.gregochr.home.thermostat.command;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.thermostat.device.ThermostatDevice;
import org.gregochr.home.thermostat.zone.ThermostatKinds;
import org.gregochr.home.thermostat.zone.ThermostatProblems;
import org.gregochr.home.thermostat.zone.ZoneCatalogue;

import tools.jackson.databind.JsonNode;

/**
 * What every command endpoint does: if the thermostat is offline, 503 before any lookup; resolve the zone key (404);
 * check the body (400); enqueue (202 with the command's ID).
 */
public final class ThermostatCommands {

    private final ThermostatDevice device;
    private final ZoneCatalogue catalogue;
    private final CommandQueues queues;

    /**
     * Creates the dispatcher.
     *
     * @param device says whether the thermostat is online
     * @param catalogue resolves zone keys
     * @param queues the service's command queues
     */
    public ThermostatCommands(ThermostatDevice device, ZoneCatalogue catalogue, CommandQueues queues) {
        this.device = device;
        this.catalogue = catalogue;
        this.queues = queues;
    }

    /**
     * Sets a zone's setpoint.
     *
     * @param zone the zone's key
     * @param body {@code {setpointC, rampSeconds?}}
     * @param clientId the caller's label
     * @return the command's ID
     */
    public CommandId setpoint(String zone, JsonNode body, String clientId) {
        ResourceId resource = resolve(zone);
        return enqueue(resource, Validation.setpoint(body), clientId);
    }

    /**
     * Sets a zone's mode.
     *
     * @param zone the zone's key
     * @param body {@code {mode}}
     * @param clientId the caller's label
     * @return the command's ID
     */
    public CommandId mode(String zone, JsonNode body, String clientId) {
        ResourceId resource = resolve(zone);
        return enqueue(resource, Validation.mode(body), clientId);
    }

    /**
     * Boosts a zone; the device ends the boost by itself.
     *
     * @param zone the zone's key
     * @param body the optional body {@code {setpointC?, minutes?}}
     * @param clientId the caller's label
     * @return the command's ID
     */
    public CommandId boost(String zone, JsonNode body, String clientId) {
        ResourceId resource = resolve(zone);
        return enqueue(resource, Validation.boost(body), clientId);
    }

    private ResourceId resolve(String zone) {
        if (!device.online()) {
            throw ThermostatProblems.offline();
        }
        if (!catalogue.has(zone)) {
            throw ThermostatProblems.unknownZone();
        }
        return ThermostatKinds.zone(ResourceKey.of(zone));
    }

    private CommandId enqueue(ResourceId resource, CommandSpec spec, String clientId) {
        return queues.enqueue(resource, spec, clientId);
    }
}
