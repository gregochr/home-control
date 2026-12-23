package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.hue.command.BrightnessStepSpec.Direction.DOWN;
import static org.gregochr.home.hue.command.BrightnessStepSpec.Direction.UP;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.testing.Eventually;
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

    private final CountDownLatch release = new CountDownLatch(1);

    private HueRig rig;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.running(org.gregochr.home.platform.core.testing.TestPatience.SOCKET);
        rig.kit.fake().serveAlways(ROOM_PATH, FakeBridge.json(200, HueRig.OK));
    }

    @AfterEach
    void stop() {
        release.countDown();
        rig.close();
    }

    private void roomIs(boolean on, double brightness) {
        rig.service.cacheChanged(Fx.changed(data -> {
            ((ObjectNode) Fx.find(data, 20).path("on")).put("on", on);
            ((ObjectNode) Fx.find(data, 20).path("dimming")).put("brightness", brightness);
        }));
    }

    private Outcome run(ResourceId group, HueSpec spec) throws Exception {
        return finished(group, rig.enqueue(group, spec));
    }

    /**
     * Waits for the command's outcome and then for the state published after it: a queue records the outcome before
     * it publishes, and until then the state still shows the command as pending.
     */
    private Outcome finished(ResourceId group, CommandId id) throws Exception {
        Outcome outcome = rig.outcome(id);
        Eventually.await("the state after the command to be published",
            () -> rig.store.get(group).pendingCommandId() == null);
        return outcome;
    }

    private static BrightnessStepSpec step(BrightnessStepSpec.Direction direction) {
        return new BrightnessStepSpec(direction, 5, null);
    }

    private static RecallSpec recall() {
        return new RecallSpec(ResourceKey.of("room_1_scene_1"), RecallMode.ACTIVE, null, null);
    }

    private List<String> roomBodies() {
        return rig.kit.fake().requestsTo(ROOM_PATH).stream().map(FakeBridge.Recorded::body).toList();
    }

    /**
     * Waits for the room's settling value to be given up. An expiry that is due while the worker still holds the
     * queue's lock is run by a thread of its own, so it may come just after the clock has moved.
     */
    private void givenUp(String what) {
        Eventually.await(what, () -> desired(Fx.ROOM_1) == null);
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
        givenUp("the off's own timer, not a new one, to run out");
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
    void aStepHeldAtTheBridgeWhileTheRoomGoesOffLeavesTheNextUpReadingItAsOff() throws Exception {
        rig.kit.fake().enqueueAt(ROOM_PATH, FakeBridge.holdUntil(release, FakeBridge.json(200, HueRig.OK)));
        CommandId held = rig.enqueue(Fx.ROOM_1, step(UP));
        rig.awaitRequestFor(held, ROOM_PATH);
        roomIs(false, 60);
        release.countDown();
        assertThat(finished(Fx.ROOM_1, held)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(desired(Fx.ROOM_1)).isNull();

        run(Fx.ROOM_1, step(UP));

        assertThat(roomBodies()).containsExactly(DELTA_UP, ON_AT_FIVE);
    }

    @Test
    void stepsInQuickSuccessionDoNotHoldAnOnPastItsOwnLimit() throws Exception {
        run(Fx.ROOM_1, new OnSpec(null));
        roomIs(false, 60);
        rig.scheduler.advance(Duration.ofSeconds(1));
        run(Fx.ROOM_1, step(UP));
        rig.scheduler.advance(Duration.ofSeconds(1));
        run(Fx.ROOM_1, step(UP));
        rig.scheduler.advance(Duration.ofSeconds(1));
        givenUp("the on's own limit to run out");

        run(Fx.ROOM_1, step(UP));

        assertThat(roomBodies()).containsExactly("{\"on\":{\"on\":true}}", DELTA_UP, DELTA_UP, ON_AT_FIVE);
    }

    @Test
    void anUpAfterARecallWithNoReportYetSendsADelta() throws Exception {
        rig.kit.fake().serveAlways(HueRig.scenePath(301), FakeBridge.json(200, HueRig.OK));
        roomIs(false, 60);
        run(Fx.ROOM_1, recall());

        run(Fx.ROOM_1, step(UP));
        run(Fx.ROOM_1, step(UP));

        assertThat(roomBodies()).containsExactly(DELTA_UP, DELTA_UP);
    }

    @Test
    void aRampWithoutFromAfterAStepBehindARecallFailsForWantOfABrightness() throws Exception {
        rig.kit.fake().serveAlways(HueRig.scenePath(301), FakeBridge.json(200, HueRig.OK));
        run(Fx.ROOM_1, recall());
        run(Fx.ROOM_1, step(UP));

        CommandId ramp = rig.enqueue(Fx.ROOM_1, new RampSpec(new RampRequest("k", Curve.LINEAR, null, 80.0, null,
            null, 60_000, null, false)));

        assertThat(rig.failed(ramp).problem().extensions()).containsEntry("reason", "no-brightness");
    }

    @Test
    void allOffSweepsAStepQueuedBeforeIt() throws Exception {
        String home = HueRig.groupedPath(24);
        rig.kit.fake().enqueueAt(ROOM_PATH, FakeBridge.holdUntil(release, FakeBridge.json(200, HueRig.OK)));
        rig.kit.fake().serveAlways(home, FakeBridge.json(200, HueRig.OK));
        CommandId running = rig.enqueue(Fx.ROOM_1, new OnSpec(null));
        rig.awaitRequestFor(running, ROOM_PATH);
        CommandId queued = rig.enqueue(Fx.ROOM_1, step(UP));
        int before = rig.scheduler.pendingTasks();

        CommandId allOff = rig.enqueue(HueKinds.HOME, new AllOffSpec(null));
        rig.scheduler.awaitPendingAbove(before);
        assertThat(rig.status(queued)).isEqualTo(new Outcome.Superseded(allOff));
        release.countDown();

        assertThat(rig.outcome(allOff)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(roomBodies()).containsExactly("{\"on\":{\"on\":true}}");
    }
}
