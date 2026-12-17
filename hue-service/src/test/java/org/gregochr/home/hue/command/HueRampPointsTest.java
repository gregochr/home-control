package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.FencedPoints;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.command.RampPoint;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The points a ramp issues, run straight through the executor where no ramp is installed on the queue. */
class HueRampPointsTest extends ExecutorTestBase {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private Outcome.Executed runPoint(RampPoint point, ResourceId resource) throws InterruptedException {
        ManualClock clock = rig.kit.clock();
        QueuedCommand command = new QueuedCommand(point, new CommandId(UUID.randomUUID()), resource,
            clock.instant(), HueRig.CLIENT, 0L, clock.ticker().getAsLong());
        return rig.executor.execute(command, ExecutionContext.of(null, null, resource, clock, clock.ticker(),
            Duration.ofSeconds(30), rig.queues.ledger()));
    }

    private static RampPoint fenced(RampPoint point) {
        return FencedPoints.fence(point);
    }

    private static RampPoint hold() {
        return RampPoint.hold(new CommandId(UUID.randomUUID()), 0L,
            new RampPoint.Hold(HueScales.BRIGHTNESS.toUnits(40.0), 300, HueFamilyProjection.LIGHTING));
    }

    @Test
    void aPointOnAGroupThatIsNotOnTheBridgeFailsUnknownResource() throws Exception {
        ResourceId attic = new ResourceId(HueKinds.SERVICE, HueKinds.ROOMS, ResourceKey.of("attic"));

        Outcome.Executed outcome = runPoint(RampPoint.of(new CommandId(UUID.randomUUID()), 0L,
            RampPoint.Kind.STEP), attic);

        assertThat(problem(outcome).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    @Test
    void aPointOfARampThatIsNotInstalledIsSkippedWithoutACall() throws Exception {
        Outcome.Executed outcome = runPoint(RampPoint.of(new CommandId(UUID.randomUUID()), 0L,
            RampPoint.Kind.STEP), Fx.ROOM_1);

        assertThat(outcome).isEqualTo(new Outcome.Succeeded(true, null));
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    @Test
    void aHoldStopsTheGlideAtTheLevelItWasGivenWithNoTransition() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK));

        Outcome.Executed outcome = runPoint(hold(), Fx.ROOM_1);

        assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
        var body = MAPPER.readTree(onlyRequest().body());
        assertThat(body.path("dimming").path("brightness").asDouble()).isEqualTo(40.0);
        assertThat(body.path("color_temperature").path("mirek").asInt()).isEqualTo(300);
        assertThat(body.path("dynamics").path("duration").asInt()).isZero();
        assertThat(body.has("on")).isFalse();
    }

    @Test
    void aHoldOfARampThatDoesNotChangeTheLevelSendsNoBrightness() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK));

        runPoint(RampPoint.hold(new CommandId(UUID.randomUUID()), 0L,
            new RampPoint.Hold(HueScales.BRIGHTNESS.toUnits(40.0), 300, HueFamilyProjection.LIGHTING, false)),
            Fx.ROOM_1);

        var body = MAPPER.readTree(onlyRequest().body());
        assertThat(body.has("dimming")).isFalse();
        assertThat(body.path("color_temperature").path("mirek").asInt()).isEqualTo(300);
        assertThat(body.path("dynamics").path("duration").asInt()).isZero();
    }

    @Test
    void aHoldOfARampThatDoesNotChangeTheColourSendsNoColourTemperature() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK));

        runPoint(RampPoint.hold(new CommandId(UUID.randomUUID()), 0L,
            new RampPoint.Hold(HueScales.BRIGHTNESS.toUnits(40.0), null, HueFamilyProjection.LIGHTING)), Fx.ROOM_1);

        var body = MAPPER.readTree(onlyRequest().body());
        assertThat(body.path("dimming").path("brightness").asDouble()).isEqualTo(40.0);
        assertThat(body.has("color_temperature")).isFalse();
    }

    @Test
    void aFencedHoldSendsNothingAndIsSkipped() throws Exception {
        Outcome.Executed outcome = runPoint(fenced(hold()), Fx.ROOM_1);

        assertThat(outcome).isEqualTo(new Outcome.Succeeded(true, null));
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    @Test
    void aPointOnAGroupWithNoGroupedLightOnTheBridgeFailsUnknownResource() throws Exception {
        rig.service.cacheChanged(Fx.changed(Fx.remove(20)));

        Outcome.Executed outcome = runPoint(RampPoint.of(new CommandId(UUID.randomUUID()), 0L,
            RampPoint.Kind.STEP), Fx.ROOM_1);

        assertThat(problem(outcome).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.kit.fake().requests()).isEmpty();
    }
}
