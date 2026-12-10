package org.gregochr.home.thermostat.device;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

/** The thermostat, as the service sees it. The only implementation is a simulation. */
public interface ThermostatDevice {

    /**
     * Returns the zones' keys.
     *
     * @return the keys
     */
    Set<String> zones();

    /**
     * Tells whether the device is reachable.
     *
     * @return true if it is
     */
    boolean online();

    /**
     * Reads a zone.
     *
     * @param zone the key
     * @return the reading, or empty for an unknown zone
     */
    Optional<ZoneReading> read(String zone);

    /**
     * Sets a zone's setpoint, ending any boost.
     *
     * @param zone the key
     * @param setpointC the target
     * @param ramp how long to take to get there, or null to jump
     * @return false if the zone is unknown
     */
    boolean setSetpoint(String zone, double setpointC, Duration ramp);

    /**
     * Sets a zone's mode.
     *
     * @param zone the key
     * @param mode the mode
     * @return false if the zone is unknown
     */
    boolean setMode(String zone, ThermostatMode mode);

    /**
     * Boosts a zone to a setpoint, to fall back by itself afterwards.
     *
     * @param zone the key
     * @param setpointC the boost setpoint
     * @param length how long the boost lasts
     * @return false if the zone is unknown
     */
    boolean boost(String zone, double setpointC, Duration length);

    /**
     * Adds a listener.
     *
     * @param listener who to tell
     */
    void addListener(DeviceListener listener);
}
