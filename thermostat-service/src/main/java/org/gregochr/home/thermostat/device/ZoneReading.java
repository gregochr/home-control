package org.gregochr.home.thermostat.device;

/**
 * What the device says about one zone.
 *
 * @param temperatureC the measured temperature
 * @param setpointC the setpoint now in force (it moves during a ramp)
 * @param mode the mode
 * @param heating whether the zone is calling for heat
 * @param boostRemainingSeconds the seconds left of a boost, or null if none
 */
public record ZoneReading(double temperatureC, double setpointC, ThermostatMode mode, boolean heating,
        Long boostRemainingSeconds) {
}
