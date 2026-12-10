package org.gregochr.home.thermostat.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.thermostat.device.SimulatedThermostat;
import org.gregochr.home.thermostat.device.ThermostatMode;
import org.gregochr.home.thermostat.zone.ThermostatFamilyProjection;
import org.gregochr.home.thermostat.zone.ThermostatFamilyProjection.ModeValue;
import org.gregochr.home.thermostat.zone.ThermostatFamilyProjection.SetpointValue;
import org.gregochr.home.thermostat.zone.ThermostatKinds;
import org.gregochr.home.thermostat.zone.ZoneCatalogue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

class ThermostatCommandsTest {

    private static final ResourceId HALL = ThermostatKinds.zone(ResourceKey.of("hall"));
    private static final CommandId ID = new CommandId(UUID.fromString("00000000-0000-0000-0000-000000000001"));
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final ManualTicker ticker = new ManualTicker();
    private final SimulatedThermostat device = new SimulatedThermostat(ticker, Duration.ofSeconds(1), 15.0);
    private final CommandQueues queues = mock(CommandQueues.class);
    private final ThermostatCommands commands = new ThermostatCommands(device, new ZoneCatalogue(device), queues);
    private final ThermostatExecutor executor = new ThermostatExecutor(device);

    @BeforeEach
    void oneZone() {
        device.addZone("hall", 18.0, 19.0);
    }

    @Test
    void aSetpointIsEnqueuedOnTheZone() {
        SetpointSpec spec = new SetpointSpec(21.0, Duration.ofSeconds(60));
        when(queues.enqueue(HALL, spec, "deck")).thenReturn(ID);
        assertThat(commands.setpoint("hall", MAPPER.readTree("{\"setpointC\":21,\"rampSeconds\":60}"), "deck"))
            .isEqualTo(ID);
        verify(queues).enqueue(HALL, spec, "deck");
        verifyNoMoreInteractions(queues);
    }

    @Test
    void aModeAndABoostAreEnqueuedOnTheZone() {
        ModeSpec mode = new ModeSpec(ThermostatMode.OFF);
        BoostSpec boost = new BoostSpec(22.0, Duration.ofMinutes(30));
        when(queues.enqueue(HALL, mode, null)).thenReturn(ID);
        when(queues.enqueue(HALL, boost, null)).thenReturn(ID);
        assertThat(commands.mode("hall", MAPPER.readTree("{\"mode\":\"off\"}"), null)).isEqualTo(ID);
        assertThat(commands.boost("hall", null, null)).isEqualTo(ID);
        verify(queues).enqueue(HALL, mode, null);
        verify(queues).enqueue(HALL, boost, null);
        verifyNoMoreInteractions(queues);
    }

    @Test
    void anUnknownZoneIs404AndAnOfflineDeviceIs503BeforeTheLookup() {
        assertThatThrownBy(() -> commands.boost("attic", null, null)).isInstanceOf(CommandRejectedException.class)
            .extracting(e -> ((CommandRejectedException) e).problem().status()).isEqualTo(404);
        device.online(false);
        assertThatThrownBy(() -> commands.boost("attic", null, null)).isInstanceOf(CommandRejectedException.class)
            .extracting(e -> ((CommandRejectedException) e).problem().status()).isEqualTo(503);
        verifyNoMoreInteractions(queues);
    }

    @Test
    void aBadBodyIsRefusedBeforeAnythingIsQueued() {
        assertThatThrownBy(() -> commands.setpoint("hall", MAPPER.readTree("{}"), null))
            .isInstanceOf(CommandRejectedException.class);
        verifyNoMoreInteractions(queues);
    }

    @Test
    void theSpecsCoverTheirOwnFamilyAndNothingElse() {
        SetpointSpec setpoint = new SetpointSpec(21.0, null);
        BoostSpec boost = new BoostSpec(22.0, Duration.ofMinutes(1));
        ModeSpec mode = new ModeSpec(ThermostatMode.OFF);
        assertThat(setpoint.covers(setpoint)).isTrue();
        assertThat(setpoint.covers(boost)).isTrue();
        assertThat(setpoint.covers(mode)).isFalse();
        assertThat(boost.covers(setpoint)).isTrue();
        assertThat(boost.covers(boost)).isTrue();
        assertThat(boost.covers(mode)).isFalse();
        assertThat(mode.covers(mode)).isTrue();
        assertThat(mode.covers(setpoint)).isFalse();
        assertThat(setpoint.desired(null)).isEqualTo(new SetpointValue(21.0));
        assertThat(boost.desired(null)).isEqualTo(new SetpointValue(22.0));
        assertThat(mode.desired(null)).isEqualTo(new ModeValue(ThermostatMode.OFF));
        assertThat(setpoint.family()).hasValue(ThermostatFamilyProjection.SETPOINT);
        assertThat(boost.family()).hasValue(ThermostatFamilyProjection.SETPOINT);
        assertThat(mode.family()).hasValue(ThermostatFamilyProjection.MODE);
        assertThat(mode.combineWith(mode)).isEqualTo(Optional.empty());
        assertThat(mode.staleAfter()).isEmpty();
        assertThat(mode.dependsOn()).isEmpty();
        assertThat(mode.readsAtRunTime()).isFalse();
        assertThat(setpoint.name()).isEqualTo("setpoint");
        assertThat(boost.name()).isEqualTo("boost");
        assertThat(mode.name()).isEqualTo("mode");
    }

    private Outcome.Executed run(ResourceId resource, ThermostatSpec spec) {
        ManualClock clock = new ManualClock();
        QueuedCommand command = new QueuedCommand(spec, ID, resource, Instant.parse("2026-12-10T10:00:00Z"), "test");
        return executor.execute(command, ExecutionContext.of(null, null, resource, clock, ticker,
            Duration.ofSeconds(30)));
    }

    @Test
    void theExecutorAppliesEachCommandToTheDevice() {
        assertThat(run(HALL, new SetpointSpec(21.0, null))).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(device.read("hall").orElseThrow().setpointC()).isEqualTo(21.0);
        assertThat(run(HALL, new ModeSpec(ThermostatMode.OFF))).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(device.read("hall").orElseThrow().mode()).isEqualTo(ThermostatMode.OFF);
        assertThat(run(HALL, new BoostSpec(23.0, Duration.ofMinutes(5)))).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(device.read("hall").orElseThrow().boostRemainingSeconds()).isEqualTo(300L);
    }

    @Test
    void theExecutorFailsACommandForAZoneThatIsGoneAndForADeviceThatWentOffline() {
        ResourceId attic = ThermostatKinds.zone(ResourceKey.of("attic"));
        assertThat(run(attic, new SetpointSpec(21.0, null))).isInstanceOfSatisfying(Outcome.Failed.class,
            failed -> assertThat(failed.problem().status()).isEqualTo(404));
        device.online(false);
        assertThat(run(HALL, new SetpointSpec(21.0, null))).isInstanceOfSatisfying(Outcome.Failed.class,
            failed -> assertThat(failed.problem().status()).isEqualTo(503));
        assertThat(Map.of()).isEmpty();
    }
}
