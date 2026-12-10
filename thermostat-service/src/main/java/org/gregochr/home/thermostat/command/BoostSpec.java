package org.gregochr.home.thermostat.command;

import java.time.Duration;
import java.util.Optional;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.thermostat.zone.ThermostatFamilyProjection;
import org.gregochr.home.thermostat.zone.ThermostatFamilyProjection.SetpointValue;

/**
 * Boosts a zone to a setpoint for a while. The device ends the boost by itself, and the service learns of it from a
 * report and a {@code boost-ended} occurrence, not from a command. It covers any earlier setpoint or boost.
 *
 * @param setpointC the boost setpoint
 * @param length how long it lasts
 */
public record BoostSpec(double setpointC, Duration length) implements ThermostatSpec {

    @Override
    public String name() {
        return "boost";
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
