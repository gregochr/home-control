package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The race between a call and its own echo: the bridge reports the new level before the call has returned, so the
 * ramp's band must already cover the value the call aims at, though the point has not yet landed.
 */
class HueRampBandRaceTest {

    private static final String ROOM_PATH = HueRig.groupedPath(20);

    private HueRig rig;
    private final CountDownLatch release = new CountDownLatch(1);

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.ramping();
        rig.kit.fake().serveAlways(ROOM_PATH, FakeBridge.json(200, HueRig.OK));
    }

    @AfterEach
    void stop() {
        release.countDown();
        rig.close();
    }

    private void roomOneReports(double brightness) {
        rig.service.cacheChanged(Fx.changed(data -> {
            ObjectNode room = Fx.find(data, 20);
            ((ObjectNode) room.path("on")).put("on", true);
            room.putObject("dimming").put("brightness", brightness);
        }));
    }

    private RampView ramp() {
        return rig.queues.ledger().ramp(Fx.ROOM_1).orElseThrow();
    }

    private double aimOf(int call) {
        return JsonMapper.builder().build().readTree(rig.kit.fake().requestsTo(ROOM_PATH).get(call).body())
            .path("dimming").path("brightness").asDouble();
    }

    @Test
    void aStepBiggerThanTheBandIsNotCancelledByItsOwnEchoThatArrivesBeforeTheCallReturns() throws Exception {
        roomOneReports(10);
        CommandId id = rig.enqueue(Fx.ROOM_1, new RampSpec(new RampRequest("k", Curve.LINEAR, 10.0, 90.0, null, null,
            4_000, null, false)));
        assertThat(rig.queues.outcomes().awaitStarted(id, TestPatience.PATIENCE)
            .get(TestPatience.SECONDS, TimeUnit.SECONDS).installed()).isTrue();
        RigPump.advanceUntilRequests(rig, Duration.ZERO, ROOM_PATH, 1);
        Eventually.await("the first call to land, so that the watch looks at the room",
            () -> ramp().armed() && !ramp().pointInFlight());
        rig.kit.fake().enqueueAt(ROOM_PATH, FakeBridge.holdUntil(release, FakeBridge.json(200, HueRig.OK)));
        RigPump.advanceUntilRequestsLeavingInFlight(rig, Duration.ofSeconds(1), ROOM_PATH, 2);
        double first = aimOf(0);
        double aimed = aimOf(1);
        assertThat(HueScales.BRIGHTNESS.toUnits(aimed)).as("a step wider than the band around the last aim")
            .isGreaterThan(HueScales.BRIGHTNESS.toUnits(first) + HueRampWatch.bandUnits(HueScales.BRIGHTNESS));

        roomOneReports(aimed);

        assertThat(rig.queues.ledger().ramp(Fx.ROOM_1)).as("the echo is the ramp's own").isPresent();
        release.countDown();
        Eventually.await("the call's result to be taken", () -> !ramp().pointInFlight());
        assertThat(rig.queues.ledger().ramp(Fx.ROOM_1)).isPresent();
        assertThat(ramp().aim()).isEqualTo(HueScales.BRIGHTNESS.toUnits(aimed));
    }
}
