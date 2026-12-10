package org.gregochr.home.thermostat.device;

import java.util.Locale;
import java.util.Optional;

/** What a zone does about its setpoint. */
public enum ThermostatMode {

    /** Never heats. */
    OFF,
    /** Heats whenever the temperature is below the setpoint. */
    HEAT,
    /** Follows the zone's schedule; the simulation treats it as {@link #HEAT}. */
    AUTO;

    /**
     * Reads a mode from its wire name.
     *
     * @param text the name, in any case
     * @return the mode, or empty if the text is none of them
     */
    public static Optional<ThermostatMode> parse(String text) {
        for (ThermostatMode mode : values()) {
            if (mode.name().equals(text.toUpperCase(Locale.ROOT))) {
                return Optional.of(mode);
            }
        }
        return Optional.empty();
    }

    /**
     * Returns the wire name.
     *
     * @return the lowercase name
     */
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }
}
