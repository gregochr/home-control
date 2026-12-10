package org.gregochr.home.thermostat.config;

import java.time.Duration;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The {@code thermostat} section of {@code config.yaml}.
 *
 * @param serverPort the port the service listens on (mapped to {@code server.port})
 * @param ambientC the temperature an unheated zone falls to
 * @param tick how long one simulation step stands for, and how often it runs
 * @param zones the simulated zones, by key
 */
@ConfigurationProperties("thermostat")
public record ThermostatProperties(@DefaultValue("8784") int serverPort, @DefaultValue("15.0") double ambientC,
        @DefaultValue("1s") Duration tick, @DefaultValue Map<String, Zone> zones) {

    /**
     * One simulated zone.
     *
     * @param temperatureC where it starts
     * @param setpointC its setpoint
     */
    public record Zone(@DefaultValue("18.0") double temperatureC, @DefaultValue("19.0") double setpointC) {
    }
}
