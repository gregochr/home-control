package org.gregochr.home.thermostat.command;

import java.time.Duration;
import java.util.Optional;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.thermostat.zone.ThermostatFamilyProjection;
import org.gregochr.home.thermostat.zone.ThermostatFamilyProjection.SetpointValue;

/**
 * Sets a zone's setpoint, ending a boost. It covers any earlier setpoint or boost.
 *
 * @param setpointC the target
 * @param ramp how long to take to reach it, or null to jump
 */
public record SetpointSpec(double setpointC, Duration ramp) implements ThermostatSpec {

    @Override
    public String name() {
        return "setpoint";
    }

    @Override
    public Optional<CommandFamily> family() {
        return Optional.of(ThermostatFamilyProjection.SETPOINT);
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return earlier instanceof SetpointSpec || earlier instanceof BoostSpec;
    }

    @Override
    public Object desired(Object before) {
        return new SetpointValue(setpointC);
    }
}
