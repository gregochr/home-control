package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueProblems;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.RampStart;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.ramp.Curve;
import org.junit.jupiter.api.Test;

/** How a ramp resolves its start from the group's state, and what makes it fail at start. No device call is made. */
class HueRampStarterTest extends ExecutorTestBase {

    private RampStart start(RampRequest request, Lighting before) throws Exception {
        Outcome outcome = DirectRuns.run(rig, Fx.ROOM_1, new RampSpec(request), before, null);
        assertThat(outcome).isInstanceOf(Outcome.Ongoing.class);
        assertThat(rig.kit.fake().requests()).as("a starter makes no device call").isEmpty();
        return ((Outcome.Ongoing) outcome).start();
    }

    private static RampRequest request(Double from, double to, Integer mirekFrom, Integer mirekTo) {
        return new RampRequest("k", Curve.LINEAR, from, to, mirekFrom, mirekTo, 60_000, null, false);
    }

    private Map<String, String> failure(RampRequest request, Lighting before) throws Exception {
        Outcome outcome = DirectRuns.run(rig, Fx.ROOM_1, new RampSpec(request), before, null);
        assertThat(problem(outcome).type()).isEqualTo(ProblemType.CONFLICT);
        return problem(outcome).extensions();
    }

    @Test
    void anAbsentFromIsTheBrightnessTheGroupHasWhenTheRampStarts() throws Exception {
        RampStart start = start(request(null, 80, null, null), new Lighting(true, 40.0, null, null));

        assertThat(start.plan().fromUnits()).isEqualTo(HueScales.BRIGHTNESS.toUnits(40.0));
        assertThat(start.onPending()).isFalse();
        assertThat(start.beforeUnits()).isEqualTo(HueScales.BRIGHTNESS.toUnits(40.0));
    }

    @Test
    void anAbsentFromOnLightsThatAreOffIsZeroAndTheRampMustTurnThemOn() throws Exception {
        RampStart start = start(request(null, 80, null, null), new Lighting(false, 40.0, null, null));

        assertThat(start.plan().fromUnits()).isEqualTo(HueScales.BRIGHTNESS.toUnits(0.0));
        assertThat(start.onPending()).isTrue();
        assertThat(start.beforeUnits()).as("what a report is judged against until a call lands").isZero();
    }

    @Test
    void anExplicitFromIsKeptWhateverTheGroupIs() throws Exception {
        RampStart start = start(request(25.0, 80, null, null), new Lighting(true, 40.0, null, null));

        assertThat(start.plan().fromUnits()).isEqualTo(HueScales.BRIGHTNESS.toUnits(25.0));
    }

    @Test
    void lightsWhoseStateIsUnknownCountAsOffAndMustBeTurnedOn() throws Exception {
        assertThat(start(request(25.0, 80, null, null), Lighting.EMPTY).onPending()).isTrue();
    }

    @Test
    void anAbsentFromOnLightsThatAreOnButReportNoBrightnessFailsNoBrightness() throws Exception {
        assertThat(failure(request(null, 80, null, null), new Lighting(true, null, null, null)))
            .containsEntry("reason", "no-brightness").containsEntry("failedStep", "ramp/start");
    }

    @Test
    void anExplicitFromNeedsNoReportedBrightness() throws Exception {
        assertThat(start(request(10.0, 80, null, null), new Lighting(true, null, null, null)).plan().fromUnits())
            .isEqualTo(HueScales.BRIGHTNESS.toUnits(10.0));
    }

    @Test
    void anAbsentMirekFromIsTheReportedColourTemperature() throws Exception {
        RampStart start = start(request(10.0, 80, null, 250), new Lighting(true, 40.0, 400, null));

        assertThat(start.plan().mirekFrom()).isEqualTo(400);
        assertThat(start.plan().mirekTo()).isEqualTo(250);
    }

    @Test
    void anExplicitMirekFromWinsOverTheReportedOne() throws Exception {
        assertThat(start(request(10.0, 80, 454, 250), new Lighting(true, 40.0, 400, null)).plan().mirekFrom())
            .isEqualTo(454);
    }

    @Test
    void aMirekToWithNoMirekFromAndNoReportedColourTemperatureFailsNoMirek() throws Exception {
        assertThat(failure(request(10.0, 80, null, 250), new Lighting(true, 40.0, null, null)))
            .containsEntry("reason", "no-mirek").containsEntry("failedStep", "ramp/start");
    }

    @Test
    void aRampWithNoColourAtAllNeedsNoReportedColourTemperature() throws Exception {
        assertThat(start(request(10.0, 80, null, null), new Lighting(true, 40.0, null, null)).plan().mirekFrom())
            .isNull();
    }

    @Test
    void theStartCarriesTheLimitSoTheInstallCanEnforceItAcrossGroups() throws Exception {
        RampStart start = start(request(10.0, 80, null, null), new Lighting(true, 40.0, null, null));

        assertThat(start.limit().problem()).isEqualTo(HueProblems.rampLimit());
        assertThat(start.limit().max()).isPositive();
    }

    @Test
    void theOverlappingGroupsAreTheOnesSharingALightAndNeverTheHome() throws Exception {
        RampStart start = start(request(10.0, 80, null, null), new Lighting(true, 40.0, null, null));

        assertThat(start.overlaps()).containsExactlyInAnyOrder(Fx.ZONE_A, Fx.ZONE_B);
    }

    @Test
    void aDefaultedFromEqualToToIsANoopRampThatSucceedsWithoutCalls() throws Exception {
        RampStart start = start(request(null, 40, null, null), new Lighting(true, 40.0, null, null));

        assertThat(start.noop()).isTrue();
    }

    @Test
    void theStartInstantIsTheClientsOrNow() throws Exception {
        RampStart start = start(request(10.0, 80, null, null), Lighting.EMPTY);

        assertThat(start.startAt()).isEqualTo(rig.kit.clock().instant());
        assertThat(start.rampKey()).isEqualTo("k");
        assertThat(start.thenOff()).isFalse();
        assertThat(List.copyOf(start.members())).isEmpty();
    }

    @Test
    void aRampWithNoStartStartsWhenItWasAcceptedNotWhenItsCommandRuns() throws Exception {
        Instant accepted = rig.kit.clock().instant();
        long acceptedTick = rig.kit.clock().ticker().getAsLong();
        rig.kit.clock().advance(Duration.ofSeconds(40));
        RampRequest request = new RampRequest("k", Curve.LINEAR, 10.0, 80.0, null, null, 60_000, null, false,
            accepted);

        RampStart start = start(request, Lighting.EMPTY);

        assertThat(start.startAt()).isEqualTo(accepted);
        assertThat(start.startTick()).isEqualTo(acceptedTick);
    }

    @Test
    void aStartTheClientNamedWinsOverTheAcceptanceTime() throws Exception {
        Instant named = rig.kit.clock().instant().plusSeconds(600);
        RampRequest request = new RampRequest("k", Curve.LINEAR, 10.0, 80.0, null, null, 60_000, named, false,
            rig.kit.clock().instant());

        assertThat(start(request, Lighting.EMPTY).startAt()).isEqualTo(named);
    }
}
