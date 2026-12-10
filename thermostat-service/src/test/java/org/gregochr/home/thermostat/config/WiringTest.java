package org.gregochr.home.thermostat.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.time.Duration;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.thermostat.device.SimulatedThermostat;
import org.gregochr.home.thermostat.device.ThermostatMode;
import org.gregochr.home.thermostat.device.ZoneReading;
import org.gregochr.home.thermostat.zone.ThermostatKinds;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.Map;

class WiringTest {

    private static final ZoneReading READING = new ZoneReading(18.0, 19.0, ThermostatMode.HEAT, true, null);

    @Test
    void theReporterSendsReadingsThroughTheQueuesAndBoostEndsToTheStore() {
        CommandQueues queues = mock(CommandQueues.class);
        StateStore store = mock(StateStore.class);
        DeviceReporter reporter = new DeviceReporter(queues, store);

        reporter.changed("hall", READING);
        reporter.boostEnded("hall");

        verify(queues).updateReported(ThermostatKinds.zone(ResourceKey.of("hall")), READING);
        verify(store).publishOccurrence(ThermostatKinds.zone(ResourceKey.of("hall")),
            new DeviceReporter.BoostEnded());
        verifyNoMoreInteractions(queues, store);
        assertThat(new DeviceReporter.BoostEnded().event()).isEqualTo("boost-ended");
    }

    @Test
    void theSimulationStepsOnEveryTickWhileRunningAndStopsWhenStopped() {
        ManualTicker ticker = new ManualTicker();
        ManualScheduler scheduler = new ManualScheduler();
        SimulatedThermostat device = new SimulatedThermostat(ticker, Duration.ofSeconds(1), 15.0);
        device.addZone("hall", 18.0, 19.0);
        SimulationLifecycle lifecycle = new SimulationLifecycle(device, scheduler, Duration.ofSeconds(1));

        assertThat(lifecycle.isRunning()).isFalse();
        lifecycle.stop();
        lifecycle.start();
        assertThat(lifecycle.isRunning()).isTrue();
        scheduler.advance(Duration.ofSeconds(2));
        assertThat(device.read("hall").orElseThrow().temperatureC()).isEqualTo(18.4);
        lifecycle.stop();
        assertThat(lifecycle.isRunning()).isFalse();
        scheduler.advance(Duration.ofSeconds(2));
        assertThat(device.read("hall").orElseThrow().temperatureC()).isEqualTo(18.4);
        assertThat(lifecycle.getPhase()).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void thePropertiesHaveDefaultsAndBindZones() {
        ThermostatProperties defaults = new Binder(new MapConfigurationPropertySource(Map.of()))
            .bindOrCreate("thermostat", ThermostatProperties.class);
        assertThat(defaults.serverPort()).isEqualTo(8784);
        assertThat(defaults.ambientC()).isEqualTo(15.0);
        assertThat(defaults.tick()).isEqualTo(Duration.ofSeconds(1));
        assertThat(defaults.zones()).isEmpty();

        ThermostatProperties bound = new Binder(new MapConfigurationPropertySource(Map.of(
            "thermostat.zones.hall.temperature-c", "17", "thermostat.zones.lounge.setpoint-c", "21")))
            .bindOrCreate("thermostat", ThermostatProperties.class);
        assertThat(bound.zones().get("hall")).isEqualTo(new ThermostatProperties.Zone(17.0, 19.0));
        assertThat(bound.zones().get("lounge")).isEqualTo(new ThermostatProperties.Zone(18.0, 21.0));
    }

    @Test
    void theApiSummariesNameEveryCommandAndTheCatalogue() {
        assertThat(ThermostatApiSummaries.all().of("PUT", "/v1/zones/{key}/setpoint")).isPresent();
        assertThat(ThermostatApiSummaries.all().of("PUT", "/v1/zones/{key}/mode")).isPresent();
        assertThat(ThermostatApiSummaries.all().of("POST", "/v1/zones/{key}/boost")).isPresent();
        assertThat(ThermostatApiSummaries.all().of("GET", "/v1/catalogue")).isPresent();
    }
}
