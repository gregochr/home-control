package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Future;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.FencedPoints;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.command.RampPoint;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

/**
 * The points of a ramp that is installed on the queue, run straight through the executor on the test's thread (the
 * runner is never woken, so nothing else issues one): what a point does when it is fenced, when another ramp holds
 * the bridge budget, and when its ramp goes nowhere.
 */
class HueRampPointsInstalledTest {

    private static final String ROOM_PATH = HueRig.groupedPath(20);

    private HueRig rig;
    private CommandId ramp;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.ramping();
        rig.kit.fake().serveAlways(ROOM_PATH, FakeBridge.json(200, HueRig.OK));
        rig.service.cacheChanged(Fx.changed(data -> ((ObjectNode) Fx.find(data, 20).path("on")).put("on", true)));
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private void install(RampRequest request) throws Exception {
        ramp = rig.enqueue(Fx.ROOM_1, new RampSpec(request));
        assertThat(rig.queues.outcomes().awaitStarted(ramp, Duration.ofMinutes(5)).get().installed()).isTrue();
    }

    private static RampRequest linear(double from, double to) {
        return new RampRequest("k", Curve.LINEAR, from, to, null, null, 60_000, null, false);
    }

    private QueuedCommand queued(RampPoint point) {
        ManualClock clock = rig.kit.clock();
        return new QueuedCommand(point, new CommandId(UUID.randomUUID()), Fx.ROOM_1, clock.instant(), HueRig.CLIENT,
            0L, clock.ticker().getAsLong());
    }

    private Outcome.Executed runPoint(RampPoint point) throws InterruptedException {
        ManualClock clock = rig.kit.clock();
        return rig.executor.execute(queued(point), ExecutionContext.of(null, null, Fx.ROOM_1, clock, clock.ticker(),
            Duration.ofSeconds(30), rig.queues.ledger()));
    }

    private static RampPoint fenced(RampPoint point) {
        return FencedPoints.fence(point);
    }

    @Test
    void aFencedPointOfAnInstalledRampIsSkippedWithoutACall() throws Exception {
        install(linear(10, 60));
        RampPoint point = fenced(RampPoint.of(ramp, 0L, RampPoint.Kind.STEP));

        assertThat(runPoint(point)).isEqualTo(new Outcome.Succeeded(true, null));
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    @Test
    void aPointWhileAnotherRampHoldsTheBudgetSendsNothingAndLeavesTheBudgetWhereItWas() throws Exception {
        install(linear(10, 60));
        CommandId other = new CommandId(UUID.randomUUID());
        assertThat(rig.pacer.tryHold(other)).isTrue();

        assertThat(runPoint(RampPoint.of(ramp, 0L, RampPoint.Kind.STEP))).isEqualTo(new Outcome.Succeeded(true, null));

        assertThat(rig.kit.fake().requests()).isEmpty();
        assertThat(rig.pacer.tryHold(other)).as("the other ramp still holds the budget").isTrue();
        assertThat(rig.pacer.tryHold(ramp)).as("and this ramp does not").isFalse();
    }

    @Test
    void aPointFencedWhileItWaitsForItsTurnAtTheLimiterSendsNothing() throws Exception {
        install(linear(10, 60));
        assertThat(DirectRuns.run(rig, Fx.ROOM_1, new OnSpec(null), null, null)).isInstanceOf(Outcome.Succeeded.class);
        RampPoint point = RampPoint.of(ramp, 0L, RampPoint.Kind.STEP);
        Future<Outcome.Executed> call = DirectRuns.async(() -> runPoint(point));
        rig.kit.awaitWaits(1);

        fenced(point);
        rig.kit.clock().advance(Duration.ofSeconds(1));

        assertThat(call.get()).isEqualTo(new Outcome.Succeeded(true, null));
        assertThat(rig.kit.fake().requests()).as("only the first command's call").hasSize(1);
        assertThat(rig.pacer.tryHold(new CommandId(UUID.randomUUID()))).as("the budget was given back").isTrue();
    }

    @Test
    void theEndOfARampThatGoesNowhereWritesNothingAndLandsWhereItIs() throws Exception {
        install(linear(50, 50));
        rig.scheduler.advance(Duration.ofSeconds(61));

        assertThat(rig.outcome(ramp)).isInstanceOf(Outcome.Succeeded.class);
        assertThat(rig.kit.fake().requests()).isEmpty();
    }
}
