package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.hue.command.BrightnessStepSpec.Direction.DOWN;
import static org.gregochr.home.hue.command.BrightnessStepSpec.Direction.UP;

import java.time.Duration;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.state.CancelReason;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.node.ObjectNode;

/** What a brightness step does to ramps (STEP-10 3 and 4), with the runner attached and no clock step taken. */
class BrightnessStepRampTest {

    private HueRig rig;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.ramping();
        rig.kit.fake().serveAlways(HueRig.groupedPath(20), FakeBridge.json(200, HueRig.OK));
        rig.kit.fake().serveAlways(HueRig.groupedPath(21), FakeBridge.json(200, HueRig.OK));
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private CommandId rampOnRoomOne() throws Exception {
        CommandId id = rig.enqueue(Fx.ROOM_1, new RampSpec(new RampRequest("k", Curve.LINEAR, 10.0, 60.0, null,
            null, 60_000, null, false)));
        assertThat(rig.queues.outcomes().awaitStarted(id, Duration.ofMinutes(5)).get().installed()).isTrue();
        return id;
    }

    private Outcome run(ResourceId group, BrightnessStepSpec spec) throws Exception {
        return rig.outcome(rig.enqueue(group, spec));
    }

    private void assertOverridden(CommandId ramp) throws Exception {
        assertThat(rig.outcome(ramp)).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.OVERRIDDEN));
    }

    private void assertRunning(CommandId ramp) {
        assertThat(rig.queues.ledger().ramp(Fx.ROOM_1)).isPresent();
        assertThat(rig.queues.status(ramp).orElseThrow().outcome()).isNull();
    }

    @Test
    void aRampWithoutFromStraightAfterAStepStartsFromTheReportedLevel() throws Exception {
        rig.service.cacheChanged(Fx.changed(data -> ((ObjectNode) Fx.find(data, 20).path("dimming"))
            .put("brightness", 40.0)));
        run(Fx.ROOM_1, new BrightnessStepSpec(UP, 5, null));

        CommandId id = rig.enqueue(Fx.ROOM_1, new RampSpec(new RampRequest("k", Curve.LINEAR, null, 80.0, null,
            null, 60_000, null, false)));

        assertThat(rig.queues.outcomes().awaitStarted(id, Duration.ofMinutes(5)).get().installed()).isTrue();
        assertThat(rig.queues.ledger().ramp(Fx.ROOM_1).orElseThrow().plan().fromUnits())
            .isEqualTo(HueScales.BRIGHTNESS.toUnits(40.0));
    }

    @Test
    void aStepCancelsItsOwnGroupsRamp() throws Exception {
        CommandId ramp = rampOnRoomOne();
        assertThat(run(Fx.ROOM_1, new BrightnessStepSpec(UP, 5, null))).isEqualTo(new Outcome.Succeeded(false, null));
        assertOverridden(ramp);
    }

    @Test
    void aStepCancelsAnOverlappingGroupsRamp() throws Exception {
        CommandId ramp = rampOnRoomOne();
        assertThat(run(Fx.ZONE_A, new BrightnessStepSpec(DOWN, 5, null)))
            .isEqualTo(new Outcome.Succeeded(false, null));
        assertOverridden(ramp);
    }

    @Test
    void aDownThatDoesNothingLeavesAnOverlappingZonesRampRunning() throws Exception {
        CommandId ramp = rampOnRoomOne();

        assertThat(run(Fx.ZONE_B, new BrightnessStepSpec(DOWN, 5, null)))
            .isEqualTo(new Outcome.Succeeded(true, null));

        assertRunning(ramp);
        assertThat(rig.kit.fake().requestsTo(HueRig.groupedPath(22))).isEmpty();
    }

    @Test
    void aStepRefusedForWantOfDimmableLightsLeavesAnOverlappingRampRunning() throws Exception {
        CommandId ramp = rampOnRoomOne();
        rig.service.cacheChanged(Fx.changed(data -> ((ObjectNode) Fx.find(data, 21)).remove("dimming")));

        assertThat(run(Fx.ZONE_A, new BrightnessStepSpec(UP, 5, null))).isInstanceOf(Outcome.Failed.class);

        assertRunning(ramp);
    }
}
