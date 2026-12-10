package org.gregochr.home.thermostat.zone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.thermostat.device.SimulatedThermostat;
import org.gregochr.home.thermostat.device.ThermostatMode;
import org.gregochr.home.thermostat.device.ZoneReading;
import org.gregochr.home.thermostat.zone.ThermostatFamilyProjection.ModeValue;
import org.gregochr.home.thermostat.zone.ThermostatFamilyProjection.SetpointValue;
import org.junit.jupiter.api.Test;

class ZoneTest {

    private static final ZoneReading READING = new ZoneReading(18.0, 19.0, ThermostatMode.HEAT, true, null);

    private final ThermostatFamilyProjection projection = new ThermostatFamilyProjection();
    private final SimulatedThermostat device = new SimulatedThermostat(new ManualTicker(), Duration.ofSeconds(1),
        15.0);

    @Test
    void theProjectionReadsEachFamilyOutOfAReading() {
        assertThat(projection.reported(READING, ThermostatFamilyProjection.SETPOINT))
            .isEqualTo(new SetpointValue(19.0));
        assertThat(projection.reported(READING, ThermostatFamilyProjection.MODE))
            .isEqualTo(new ModeValue(ThermostatMode.HEAT));
    }

    @Test
    void theProjectionKnowsNothingOfNoReportOrAnotherFamily() {
        assertThat(projection.reported(null, ThermostatFamilyProjection.SETPOINT)).isNull();
        assertThat(projection.reported(READING, io())).isNull();
    }

    @Test
    void aSetpointSettlesWithinATwentiethOfADegreeAndNotBeyond() {
        assertThat(projection.settledBy(ThermostatFamilyProjection.SETPOINT, new SetpointValue(21.0),
            new SetpointValue(21.04))).isTrue();
        assertThat(projection.settledBy(ThermostatFamilyProjection.SETPOINT, new SetpointValue(21.0),
            new SetpointValue(20.9))).isFalse();
    }

    @Test
    void aModeSettlesOnlyOnTheSameMode() {
        assertThat(projection.settledBy(ThermostatFamilyProjection.MODE, new ModeValue(ThermostatMode.OFF),
            new ModeValue(ThermostatMode.OFF))).isTrue();
        assertThat(projection.settledBy(ThermostatFamilyProjection.MODE, new ModeValue(ThermostatMode.OFF),
            new ModeValue(ThermostatMode.HEAT))).isFalse();
        assertThat(projection.settledBy(ThermostatFamilyProjection.MODE, "off", "off")).isFalse();
    }

    @Test
    void theAvailabilityFollowsTheDevice() {
        ThermostatAvailability availability = new ThermostatAvailability(device);
        assertThat(availability.offline(ThermostatKinds.zone(ResourceKey.of("hall")), ResourceState.EMPTY))
            .isFalse();
        device.online(false);
        assertThat(availability.offline(ThermostatKinds.zone(ResourceKey.of("hall")), ResourceState.EMPTY))
            .isTrue();
    }

    @Test
    void theCatalogueListsSortedKeysAndResolvesOnlyValidOnes() {
        device.addZone("lounge", 18.0, 19.0);
        device.addZone("hall", 18.0, 19.0);
        ZoneCatalogue catalogue = new ZoneCatalogue(device);
        assertThat(catalogue.body()).isEqualTo(new ZoneCatalogue.Body(List.of("hall", "lounge"),
            List.of("hall", "lounge")));
        assertThat(catalogue.has("hall")).isTrue();
        assertThat(catalogue.has("attic")).isFalse();
        assertThat(catalogue.has("Bad Key")).isFalse();
        assertThat(catalogue.online()).isTrue();
    }

    @Test
    void theProblemsHaveTheirStatuses() {
        assertThat(ThermostatProblems.offline().problem().status()).isEqualTo(503);
        assertThat(ThermostatProblems.unknownZone().problem().status()).isEqualTo(404);
        assertThat(ThermostatProblems.invalid("x").problem().detail()).isEqualTo("x");
    }

    @Test
    void aScheduleIsACopy() {
        List<ScheduleState.Entry> entries = new java.util.ArrayList<>();
        entries.add(new ScheduleState.Entry("mon", "06:00", 20.0));
        ScheduleState state = new ScheduleState(entries);
        entries.clear();
        assertThat(state.entries()).hasSize(1);
        assertThatThrownBy(() -> state.entries().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void theKindsNameTheirResources() {
        assertThat(ThermostatKinds.zone(ResourceKey.of("hall")).identity()).isEqualTo("thermostat:zones/hall");
        assertThat(ThermostatKinds.schedule(ResourceKey.of("hall")).identity())
            .isEqualTo("thermostat:schedules/hall");
    }

    private static org.gregochr.home.platform.core.command.CommandFamily io() {
        return org.gregochr.home.platform.core.command.CommandFamily.of("other");
    }
}
