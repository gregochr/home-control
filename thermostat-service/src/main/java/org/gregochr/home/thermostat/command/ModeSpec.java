package org.gregochr.home.thermostat.command;

import java.util.Optional;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.thermostat.device.ThermostatMode;
import org.gregochr.home.thermostat.zone.ThermostatFamilyProjection;
import org.gregochr.home.thermostat.zone.ThermostatFamilyProjection.ModeValue;

/**
 * Sets a zone's mode. It covers any earlier mode command.
 *
 * @param mode the mode
 */
public record ModeSpec(ThermostatMode mode) implements ThermostatSpec {

    @Override
    public String name() {
        return "mode";
    }

    @Override
    public Optional<CommandFamily> family() {
        return Optional.of(ThermostatFamilyProjection.MODE);
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return earlier instanceof ModeSpec;
    }

    @Override
    public Object desired(Object before) {
        return new ModeValue(mode);
    }
}
