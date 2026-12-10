package org.gregochr.home.thermostat.config;


import org.gregochr.home.platform.core.command.AvailabilityCheck;
import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.FamilyProjection;
import org.gregochr.home.platform.web.openapi.ApiSummaries;
import org.gregochr.home.platform.web.spi.ServiceDescriptor;
import org.gregochr.home.thermostat.command.ThermostatCommands;
import org.gregochr.home.thermostat.command.ThermostatExecutor;
import org.gregochr.home.thermostat.device.ThermostatDevice;
import org.gregochr.home.thermostat.zone.ThermostatAvailability;
import org.gregochr.home.thermostat.zone.ThermostatFamilyProjection;
import org.gregochr.home.thermostat.zone.ThermostatKinds;
import org.gregochr.home.thermostat.zone.ZoneCatalogue;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires thermostat-service. It only delegates: every rule lives in a plain class. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ThermostatProperties.class)
public class ThermostatBeans {

    /**
     * Declares the service, which switches on the platform's queues, state store and {@code /v1} endpoints.
     *
     * @return the descriptor
     */
    @Bean
    ServiceDescriptor serviceDescriptor() {
        return new ServiceDescriptor(ThermostatKinds.SERVICE);
    }

    /**
     * The zones the device has.
     *
     * @param device the device
     * @return the catalogue
     */
    @Bean
    ZoneCatalogue zoneCatalogue(ThermostatDevice device) {
        return new ZoneCatalogue(device);
    }

    /**
     * Tells the queues that the thermostat is offline, so a command gets 503 at once.
     *
     * @param device the device
     * @return the check
     */
    @Bean
    AvailabilityCheck availabilityCheck(ThermostatDevice device) {
        return new ThermostatAvailability(device);
    }

    /**
     * The operations' summaries for the OpenAPI document.
     *
     * @return the summaries
     */
    @Bean
    ApiSummaries apiSummaries() {
        return ThermostatApiSummaries.all();
    }

    /**
     * How the queues read the setpoint and mode out of reported state.
     *
     * @return the projection
     */
    @Bean
    FamilyProjection familyProjection() {
        return new ThermostatFamilyProjection();
    }

    /**
     * Runs commands against the device.
     *
     * @param device the device
     * @return the executor
     */
    @Bean
    CommandExecutor commandExecutor(ThermostatDevice device) {
        return new ThermostatExecutor(device);
    }

    /**
     * What every command endpoint does.
     *
     * @param device the device
     * @param catalogue the zones
     * @param queues the command queues
     * @return the dispatcher
     */
    @Bean
    ThermostatCommands thermostatCommands(ThermostatDevice device, ZoneCatalogue catalogue, CommandQueues queues) {
        return new ThermostatCommands(device, catalogue, queues);
    }
}
