package org.gregochr.home.thermostat.zone;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.FamilyProjection;
import org.gregochr.home.thermostat.device.ThermostatMode;
import org.gregochr.home.thermostat.device.ZoneReading;

/** How thermostat-service reads its two command families out of a zone's reported state. */
public final class ThermostatFamilyProjection implements FamilyProjection {

    /** The setpoint: set-setpoint and boost. */
    public static final CommandFamily SETPOINT = CommandFamily.of("setpoint");
    /** The mode. */
    public static final CommandFamily MODE = CommandFamily.of("mode");

    /** How far a reported setpoint may be from the one asked for, in degrees, and still settle it. */
    static final double TOLERANCE = 0.05;

    /**
     * The setpoint family's value.
     *
     * @param setpointC the setpoint
     */
    public record SetpointValue(double setpointC) {
    }

    /**
     * The mode family's value.
     *
     * @param mode the mode
     */
    public record ModeValue(ThermostatMode mode) {
    }

    @Override
    public Object reported(Object reportedState, CommandFamily family) {
        if (!(reportedState instanceof ZoneReading zone)) {
            return null;
        }
        if (SETPOINT.equals(family)) {
            return new SetpointValue(zone.setpointC());
        }
        return MODE.equals(family) ? new ModeValue(zone.mode()) : null;
    }

    @Override
    public boolean settledBy(CommandFamily family, Object settling, Object reported) {
        if (settling instanceof SetpointValue want && reported instanceof SetpointValue got) {
            return Math.abs(want.setpointC() - got.setpointC()) <= TOLERANCE;
        }
        return settling instanceof ModeValue && settling.equals(reported);
    }
}
