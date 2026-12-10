package org.gregochr.home.thermostat.config;

import java.util.List;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.gregochr.home.thermostat.device.SimulatedThermostat;
import org.gregochr.home.thermostat.zone.ScheduleState;
import org.gregochr.home.thermostat.zone.ThermostatKinds;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

/** Wires the simulated device: its zones, how it reports to the platform and the steps it takes. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ThermostatProperties.class)
public class SimulationBeans {

    /**
     * The simulated device, with the zones the configuration names.
     *
     * @param properties the {@code thermostat} section
     * @param ticker the monotonic source
     * @return the device
     */
    @Bean
    SimulatedThermostat device(ThermostatProperties properties,
            @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker) {
        SimulatedThermostat device = new SimulatedThermostat(ticker, properties.tick(), properties.ambientC());
        properties.zones().forEach((key, zone) -> device.addZone(ResourceKey.of(key).value(), zone.temperatureC(),
            zone.setpointC()));
        return device;
    }

    /**
     * Registers every zone and schedule with the queues once every bean exists, and connects the device's reports
     * to them.
     *
     * @param device the device
     * @param queues the command queues
     * @param store the state store
     * @return the initializer
     */
    @Bean
    SmartInitializingSingleton registerResources(SimulatedThermostat device, CommandQueues queues,
            StateStore store) {
        return () -> {
            for (String zone : device.zones()) {
                ResourceKey key = ResourceKey.of(zone);
                queues.register(ThermostatKinds.zone(key));
                queues.updateReported(ThermostatKinds.zone(key), device.read(zone).orElseThrow());
                queues.register(ThermostatKinds.schedule(key));
                queues.updateReported(ThermostatKinds.schedule(key), new ScheduleState(List.of(
                    new ScheduleState.Entry("mon-fri", "06:30", 20.0),
                    new ScheduleState.Entry("mon-fri", "22:00", 16.0))));
            }
            device.addListener(new DeviceReporter(queues, store));
        };
    }

    /**
     * Runs the simulation's steps while the application is up.
     *
     * @param device the device
     * @param scheduler the platform's scheduler
     * @param properties the {@code thermostat} section
     * @return the lifecycle
     */
    @Bean
    @DependsOn("serviceLifecycle")
    SmartLifecycle simulationLifecycle(SimulatedThermostat device, Scheduler scheduler,
            ThermostatProperties properties) {
        return new SimulationLifecycle(device, scheduler, properties.tick());
    }
}
