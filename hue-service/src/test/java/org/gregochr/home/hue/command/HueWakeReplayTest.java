package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Replays what the bridge reported on the hardware during a wake ramp (check 2 of step 9f), through the real queue,
 * runner and watch on manual time: a wake ramp calls every minute and glides a minute, and while the glide runs the
 * bridge reports values from part-way through it, which can lag by most of a step. The ramp must not take them for an
 * outside change, and must still do so for a report that is two glides stale.
 */
class HueWakeReplayTest {

    private static final String ROOM_PATH = HueRig.groupedPath(20);
    private static final double BEFORE = 5.14;

    private HueRig rig;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.ramping();
        rig.kit.fake().serveAlways(ROOM_PATH, FakeBridge.json(200, HueRig.OK));
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private void roomOneReports(double brightness) {
        rig.service.cacheChanged(Fx.changed(data -> {
            ObjectNode room = Fx.find(data, 20);
            ((ObjectNode) room.path("on")).put("on", true);
            room.putObject("dimming").put("brightness", brightness);
        }));
    }

    /**
     * A report the ramp's watch has judged by the time this returns: a report is delivered on the caller's thread,
     * under the queue's lock, so the verdict has been taken (and the ramp ended, if it is to end) when it returns. The
     * judged counter proves the watch ran, so no assertion that follows can pass before the evaluation.
     */
    private void reportJudged(double brightness) {
        int before = rig.judged.get();
        roomOneReports(brightness);
        assertThat(rig.judged.get()).as("the watch judged the report").isGreaterThan(before);
    }

    private RampView ramp() {
        return rig.queues.ledger().ramp(Fx.ROOM_1).orElseThrow();
    }

    private double aimOf(int call) {
        return JsonMapper.builder().build().readTree(rig.kit.fake().requestsTo(ROOM_PATH).get(call).body())
            .path("dimming").path("brightness").asDouble();
    }

    /** Moves the clock, and takes the call of the ramp that falls due if there is one. */
    private void advance(int seconds, int calls) {
        advance(Duration.ofSeconds(seconds), calls);
    }

    private void advance(Duration step, int calls) {
        RigPump.advanceUntilRequests(rig, step, ROOM_PATH, calls);
        Eventually.await("call " + calls + " to land", () -> ramp().armed() && !ramp().pointInFlight());
    }

    private void assertRampIsRunning(String why) {
        assertThat(rig.queues.ledger().ramp(Fx.ROOM_1)).as(why).isPresent();
    }

    @Test
    void aWakeRampIsNotCancelledByTheBridgesInFlightReportsOfAGlideThatEndedWithTheNextCall() throws Exception {
        roomOneReports(BEFORE);
        CommandId id = rig.enqueue(Fx.ROOM_1, new RampSpec(new RampRequest("k", Curve.WAKE, 1.0, 100.0, null, null,
            600_000, null, false)));
        assertThat(rig.queues.outcomes().awaitStarted(id, TestPatience.PATIENCE)
            .get(TestPatience.SECONDS, TimeUnit.SECONDS).installed()).isTrue();

        advance(0, 1);
        double first = aimOf(0);
        reportJudged(first);
        advance(58, 1);
        reportJudged(8.9);
        assertRampIsRunning("58 s: a value between the level before the ramp and the first aim");
        advance(2, 2);
        double second = aimOf(1);
        reportJudged(second);
        advance(58, 2);
        double lagging = first + 0.62 * (second - first);
        reportJudged(lagging);
        assertRampIsRunning("a report from the glide that is about to end");

        advance(2, 3);
        reportJudged(lagging);
        assertRampIsRunning("the report is still part of the glide before the one that has just begun");
        advance(5, 3);
        reportJudged(lagging);
        assertRampIsRunning("125 s: the glide before the one under way may still be reported");
        advance(25, 3);
        reportJudged(lagging);
        assertRampIsRunning("150 s");
        advance(28, 3);
        reportJudged(lagging);
        assertRampIsRunning("178 s: a whole glide after the call that began it");

        advance(2, 4);
        advance(Duration.ofMillis(500), 4);
        reportJudged(lagging);

        assertThat(rig.outcome(id)).as("180.5 s: glide 2 ended 60.5 s ago, so the same value is somebody else's")
            .isInstanceOfSatisfying(Outcome.Cancelled.class,
                cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.EXTERNAL_CHANGE));
    }
}
