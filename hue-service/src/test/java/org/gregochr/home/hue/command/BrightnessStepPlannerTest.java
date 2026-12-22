package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.hue.command.BrightnessStepSpec.Direction.DOWN;
import static org.gregochr.home.hue.command.BrightnessStepSpec.Direction.UP;

import java.time.Duration;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.state.CancelReason;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.node.ObjectNode;

/**
 * Brightness steps in the platform's real planner, on queues whose workers have not started, so every command stays
 * queued and can be seen. The staleness tests start the workers after moving the clock.
 */
class BrightnessStepPlannerTest {

    private HueRig rig;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.planning();
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private Object desired() {
        return rig.store.get(Fx.ROOM_1).desired().get("lighting");
    }

    private void roomIsOff() {
        rig.service.cacheChanged(Fx.changed(data -> ((ObjectNode) Fx.find(data, 20).path("on")).put("on", false)));
    }

    private CommandId step(BrightnessStepSpec.Direction direction, int amount) {
        return rig.enqueue(Fx.ROOM_1, new BrightnessStepSpec(direction, amount, null));
    }

    private CommandId recall() {
        return rig.enqueue(Fx.ROOM_1, new RecallSpec(ResourceKey.of("room_1_scene_1"), RecallMode.ACTIVE, null,
            null));
    }

    private void assertQueued(CommandId... ids) {
        for (CommandId id : ids) {
            assertThat(rig.phase(id)).isEqualTo(CommandStatus.Phase.QUEUED);
        }
    }

    @Test
    void tenUpsBecomeOneCommandOfTheSummedAmountUnderTheLastId() {
        roomIsOff();
        CommandId[] ids = new CommandId[10];
        for (int index = 0; index < ids.length; index++) {
            ids[index] = step(UP, 5);
        }
        for (int index = 0; index < ids.length - 1; index++) {
            assertThat(rig.status(ids[index])).isEqualTo(new Outcome.Merged(ids[ids.length - 1]));
        }
        assertQueued(ids[9]);
        assertThat(desired()).as("on at the summed step, from off").isEqualTo(new Lighting(true, 50.0, null, null));
    }

    @Test
    void aMergedStepKeepsTheFirstStepsFiveSeconds() throws Exception {
        CommandId first = step(UP, 5);
        rig.kit.clock().advance(Duration.ofSeconds(3));
        CommandId second = step(UP, 5);
        rig.kit.clock().advance(Duration.ofMillis(2001));
        rig.queues.start();

        assertThat(rig.status(first)).isEqualTo(new Outcome.Merged(second));
        assertThat(rig.outcome(second)).isEqualTo(new Outcome.DroppedStale());
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    @Test
    void aStepBehindARampStillQueuedOverridesItSoItNeverStarts() throws Exception {
        rig.kit.fake().enqueue(FakeBridge.json(200, HueRig.OK));
        CommandId ramp = rig.enqueue(Fx.ROOM_1, new RampSpec(new RampRequest("k", Curve.LINEAR, 10.0, 60.0, null,
            null, 60_000, null, false)));
        CommandId step = step(UP, 5);
        assertQueued(ramp, step);

        rig.queues.start();

        assertThat(rig.outcome(ramp)).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.OVERRIDDEN));
        assertThat(rig.outcome(step)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(rig.kit.fake().requests()).as("only the step's call").hasSize(1);
    }

    @Test
    void anUpThenADownStayTwo() {
        CommandId up = step(UP, 5);
        CommandId down = step(DOWN, 5);
        assertQueued(up, down);
    }

    @Test
    void aSceneThenAStepStayTwoInOrder() {
        CommandId recall = recall();
        CommandId step = step(UP, 5);
        assertQueued(recall, step);
        assertThat(desired()).isEqualTo(new Lighting(true, null, null, null));
    }

    @Test
    void aStepThenASceneIsSuperseded() {
        CommandId step = step(UP, 5);
        CommandId recall = recall();
        assertThat(rig.status(step)).isEqualTo(new Outcome.Superseded(recall));
    }

    @Test
    void aStepThenAnOffIsSuperseded() {
        CommandId step = step(UP, 5);
        CommandId off = rig.enqueue(Fx.ROOM_1, new OffSpec(null));
        assertThat(rig.status(step)).isEqualTo(new Outcome.Superseded(off));
    }

    @Test
    void aStepThenALightWithABrightnessIsSuperseded() {
        CommandId step = step(DOWN, 5);
        CommandId light = rig.enqueue(Fx.ROOM_1, new LightSpec(null, 30.0, null, null));
        assertThat(rig.status(step)).isEqualTo(new Outcome.Superseded(light));
    }

    @Test
    void aStepThenAnOnStays() {
        CommandId step = step(UP, 5);
        CommandId on = rig.enqueue(Fx.ROOM_1, new OnSpec(null));
        assertQueued(step, on);
    }

    @Test
    void aStepThenALightWithOnlyAColourStays() {
        CommandId step = step(UP, 5);
        CommandId light = rig.enqueue(Fx.ROOM_1, new LightSpec(null, null, 300, null));
        assertQueued(step, light);
    }

    @Test
    void aStepOlderThanFiveSecondsIsDroppedAsStaleWithNoCall() throws Exception {
        CommandId step = step(UP, 5);
        rig.kit.clock().advance(Duration.ofMillis(5001));
        rig.queues.start();
        assertThat(rig.outcome(step)).isEqualTo(new Outcome.DroppedStale());
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    @Test
    void aStepThatHasWaitedFiveSecondsAndNoMoreStillRuns() throws Exception {
        rig.kit.fake().enqueue(FakeBridge.json(200, HueRig.OK));
        CommandId step = step(UP, 5);
        rig.kit.clock().advance(Duration.ofSeconds(5));
        rig.queues.start();
        assertThat(rig.outcome(step)).isEqualTo(new Outcome.Succeeded(false, null));
    }
}
