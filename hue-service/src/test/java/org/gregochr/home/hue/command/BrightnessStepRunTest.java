package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.hue.command.BrightnessStepSpec.Direction.DOWN;
import static org.gregochr.home.hue.command.BrightnessStepSpec.Direction.UP;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.ramp.Curve;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.node.ObjectNode;

/**
 * Brightness steps through the real queues, where what an earlier command leaves in {@code desired} decides what a
 * step sends (STEP-10 3). Nothing here waits for time: the settle timers are on the manual scheduler.
 */
class BrightnessStepRunTest {

    private static final String ROOM_PATH = HueRig.groupedPath(20);
    private static final String DELTA_UP = "{\"dimming_delta\":{\"action\":\"up\",\"brightness_delta\":5}}";
    private static final String ON_AT_FIVE = "{\"on\":{\"on\":true},\"dimming\":{\"brightness\":5}}";

    private HueRig rig;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.running(org.gregochr.home.platform.core.testing.TestPatience.SOCKET);
        rig.kit.fake().serveAlways(ROOM_PATH, FakeBridge.json(200, HueRig.OK));
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private void roomIs(boolean on, double brightness) {
        rig.service.cacheChanged(Fx.changed(data -> {
            ((ObjectNode) Fx.find(data, 20).path("on")).put("on", on);
            ((ObjectNode) Fx.find(data, 20).path("dimming")).put("brightness", brightness);
        }));
    }

    private Outcome run(ResourceId group, HueSpec spec) throws Exception {
        return rig.outcome(rig.enqueue(group, spec));
    }

    private static BrightnessStepSpec step(BrightnessStepSpec.Direction direction) {
        return new BrightnessStepSpec(direction, 5, null);
    }

    private List<String> roomBodies() {
        return rig.kit.fake().requestsTo(ROOM_PATH).stream().map(FakeBridge.Recorded::body).toList();
    }

    private Object desired(ResourceId group) {
        Map<String, Object> desired = rig.store.get(group).desired();
        return desired == null ? null : desired.get("lighting");
    }

    @Test
    void aNoopDownLeavesNoSettlingOffSoALaterUpReadsTheRoomAsLit() throws Exception {
        roomIs(false, 60);
        assertThat(run(Fx.ROOM_1, step(DOWN))).isEqualTo(new Outcome.Succeeded(true, null));
        assertThat(desired(Fx.ROOM_1)).isNull();

        roomIs(true, 80);
        run(Fx.ROOM_1, step(UP));

        assertThat(roomBodies()).containsExactly(DELTA_UP);
    }

    @Test
    void aDownBeforeTheReportKeepsTheSettlingOffThatAnOffLeft() throws Exception {
        run(Fx.ROOM_1, new OffSpec(null));
        rig.scheduler.advance(Duration.ofSeconds(2));

        assertThat(run(Fx.ROOM_1, step(DOWN))).isEqualTo(new Outcome.Succeeded(true, null));

        assertThat(desired(Fx.ROOM_1)).isEqualTo(Lighting.ofOn(false));
        rig.scheduler.advance(Duration.ofMillis(999));
        assertThat(desired(Fx.ROOM_1)).isEqualTo(Lighting.ofOn(false));
        rig.scheduler.advance(Duration.ofMillis(1));
        assertThat(desired(Fx.ROOM_1)).as("the off's own timer, not a new one").isNull();
    }

    @Test
    void anUpAfterThatDownStillReadsTheRoomAsOff() throws Exception {
        run(Fx.ROOM_1, new OffSpec(null));
        run(Fx.ROOM_1, step(DOWN));

        run(Fx.ROOM_1, step(UP));

        assertThat(roomBodies()).containsExactly("{\"on\":{\"on\":false}}", ON_AT_FIVE);
    }

    @Test
    void aNoopDownDoesNotClearTheSettlingOfAnOverlappingGroup() throws Exception {
        run(Fx.ROOM_1, new OffSpec(null));

        assertThat(run(Fx.ZONE_B, step(DOWN))).as("zone B is off in the fixture and shares light 4")
            .isEqualTo(new Outcome.Succeeded(true, null));

        assertThat(desired(Fx.ROOM_1)).isEqualTo(Lighting.ofOn(false));
    }

    @Test
    void aStepThatCallsTheBridgeClearsTheSettlingOfAnOverlappingGroup() throws Exception {
        rig.kit.fake().serveAlways(HueRig.groupedPath(22), FakeBridge.json(200, HueRig.OK));
        run(Fx.ROOM_1, new OffSpec(null));

        run(Fx.ZONE_B, step(UP));

        assertThat(desired(Fx.ROOM_1)).isNull();
    }

    @Test
    void aRampWithoutFromStraightAfterAStepFailsForWantOfABrightness() throws Exception {
        run(Fx.ROOM_1, step(UP));

        CommandId ramp = rig.enqueue(Fx.ROOM_1, new RampSpec(new RampRequest("k", Curve.LINEAR, null, 80.0, null,
            null, 60_000, null, false)));

        assertThat(rig.failed(ramp).problem().extensions()).containsEntry("reason", "no-brightness");
    }
}
