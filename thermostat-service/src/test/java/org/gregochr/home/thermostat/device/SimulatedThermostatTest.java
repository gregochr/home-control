package org.gregochr.home.thermostat.device;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SimulatedThermostatTest {

    private static final Duration TICK = Duration.ofSeconds(1);

    private final ManualTicker ticker = new ManualTicker();
    private final SimulatedThermostat device = new SimulatedThermostat(ticker, TICK, 15.0);
    private final List<String> events = new ArrayList<>();

    @BeforeEach
    void oneZone() {
        device.addZone("hall", 18.0, 19.0);
        device.addListener(new DeviceListener() {
            @Override
            public void changed(String zone, ZoneReading reading) {
                events.add("changed " + zone + " " + reading.temperatureC() + "/" + reading.setpointC());
            }

            @Override
            public void boostEnded(String zone) {
                events.add("boost-ended " + zone);
            }
        });
    }

    @Test
    void aZoneBelowItsSetpointHeatsOneStepPerTickAndStopsAtIt() {
        device.tick();
        assertThat(device.read("hall")).hasValueSatisfying(zone -> {
            assertThat(zone.temperatureC()).isEqualTo(18.2);
            assertThat(zone.heating()).isTrue();
        });
        for (int i = 0; i < 5; i++) {
            device.tick();
        }
        assertThat(device.read("hall").orElseThrow().heating()).isFalse();
        assertThat(device.read("hall").orElseThrow().temperatureC()).isEqualTo(18.9);
    }

    @Test
    void aZoneAtItsSetpointCoolsTowardsTheAmbientTemperatureButNotBelowIt() {
        device.setSetpoint("hall", 5.0, null);
        events.clear();
        for (int i = 0; i < 100; i++) {
            device.tick();
        }
        assertThat(device.read("hall").orElseThrow().temperatureC()).isEqualTo(15.0);
        assertThat(device.read("hall").orElseThrow().heating()).isFalse();
    }

    @Test
    void modeOffNeverHeatsAndAnnouncesTheChange() {
        assertThat(device.setMode("hall", ThermostatMode.OFF)).isTrue();
        device.tick();
        assertThat(device.read("hall").orElseThrow().heating()).isFalse();
        assertThat(device.read("hall").orElseThrow().mode()).isEqualTo(ThermostatMode.OFF);
        assertThat(events).startsWith("changed hall 18.0/19.0");
    }

    @Test
    void aRampMovesTheSetpointInEqualStepsToTheTarget() {
        device.setSetpoint("hall", 21.0, Duration.ofSeconds(4));
        assertThat(device.read("hall").orElseThrow().setpointC()).isEqualTo(19.0);
        device.tick();
        assertThat(device.read("hall").orElseThrow().setpointC()).isEqualTo(19.5);
        device.tick();
        device.tick();
        device.tick();
        assertThat(device.read("hall").orElseThrow().setpointC()).isEqualTo(21.0);
        device.tick();
        assertThat(device.read("hall").orElseThrow().setpointC()).isEqualTo(21.0);
    }

    @Test
    void aRampDownMovesTheSetpointDown() {
        device.setSetpoint("hall", 17.0, Duration.ofSeconds(2));
        device.tick();
        assertThat(device.read("hall").orElseThrow().setpointC()).isEqualTo(18.0);
        device.tick();
        assertThat(device.read("hall").orElseThrow().setpointC()).isEqualTo(17.0);
    }

    @Test
    void aBoostRaisesTheSetpointShowsTimeLeftAndEndsByItselfWithAnEventAfterTheReport() {
        assertThat(device.boost("hall", 22.0, Duration.ofSeconds(90))).isTrue();
        assertThat(device.read("hall").orElseThrow().setpointC()).isEqualTo(22.0);
        assertThat(device.read("hall").orElseThrow().boostRemainingSeconds()).isEqualTo(90L);
        ticker.advance(Duration.ofSeconds(60));
        device.tick();
        assertThat(device.read("hall").orElseThrow().boostRemainingSeconds()).isEqualTo(30L);
        events.clear();
        ticker.advance(Duration.ofSeconds(30));
        device.tick();
        assertThat(device.read("hall").orElseThrow().setpointC()).isEqualTo(19.0);
        assertThat(device.read("hall").orElseThrow().boostRemainingSeconds()).isNull();
        assertThat(events).hasSize(2);
        assertThat(events.get(0)).startsWith("changed hall");
        assertThat(events.get(1)).isEqualTo("boost-ended hall");
    }

    @Test
    void aSecondBoostKeepsTheSetpointFromBeforeTheFirst() {
        device.boost("hall", 22.0, Duration.ofSeconds(10));
        device.boost("hall", 24.0, Duration.ofSeconds(10));
        ticker.advance(Duration.ofSeconds(10));
        device.tick();
        assertThat(device.read("hall").orElseThrow().setpointC()).isEqualTo(19.0);
    }

    @Test
    void settingTheSetpointEndsABoostWithoutAnEvent() {
        device.boost("hall", 22.0, Duration.ofSeconds(10));
        device.setSetpoint("hall", 20.0, null);
        events.clear();
        ticker.advance(Duration.ofSeconds(10));
        device.tick();
        assertThat(device.read("hall").orElseThrow().boostRemainingSeconds()).isNull();
        assertThat(events).noneMatch(event -> event.startsWith("boost-ended"));
    }

    @Test
    void anUnchangedZoneAnnouncesNothing() {
        device.setMode("hall", ThermostatMode.OFF);
        device.setSetpoint("hall", 5.0, null);
        for (int i = 0; i < 100; i++) {
            device.tick();
        }
        events.clear();
        device.tick();
        assertThat(events).isEmpty();
    }

    @Test
    void anUnknownZoneIsRefusedByEveryCall() {
        assertThat(device.setSetpoint("attic", 20.0, null)).isFalse();
        assertThat(device.setMode("attic", ThermostatMode.HEAT)).isFalse();
        assertThat(device.boost("attic", 20.0, Duration.ofMinutes(1))).isFalse();
        assertThat(device.read("attic")).isEmpty();
        assertThat(device.zones()).isEqualTo(Set.of("hall"));
    }

    @Test
    void theDeviceCanBeMadeUnreachable() {
        assertThat(device.online()).isTrue();
        device.online(false);
        assertThat(device.online()).isFalse();
    }

    @Test
    void modesParseInAnyCaseAndPrintInLowerCase() {
        assertThat(ThermostatMode.parse("Auto")).hasValue(ThermostatMode.AUTO);
        assertThat(ThermostatMode.parse("cool")).isEmpty();
        assertThat(ThermostatMode.HEAT.wire()).isEqualTo("heat");
    }
}
