package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueueLocks;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.Eventually;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Ramps through the platform's real queues and runner against the fake bridge, on manual time. The test moves the
 * scheduler only after a wait on a signal the code under test gives (a request arriving, the ramp installed), so each
 * call's time is exact and no assertion depends on how threads interleave.
 */
class HueRampRunTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String ROOM_PATH = HueRig.groupedPath(20);
    private static final String ZONE_C_PATH = HueRig.groupedPath(23);

    private HueRig rig;
    private final CountDownLatch release = new CountDownLatch(1);

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.ramping();
        rig.kit.fake().serveAlways(ROOM_PATH, FakeBridge.json(200, HueRig.OK));
        rig.kit.fake().serveAlways(ZONE_C_PATH, FakeBridge.json(200, HueRig.OK));
    }

    @AfterEach
    void stop() {
        release.countDown();
        rig.close();
    }

    private static RampRequest linear(double from, double to, long durationMs) {
        return new RampRequest("k", Curve.LINEAR, from, to, null, null, durationMs, null, false);
    }

    private void roomOneIs(boolean on) {
        rig.service.cacheChanged(Fx.changed(data -> ((ObjectNode) Fx.find(data, 20).path("on")).put("on", on)));
    }

    /** Posts a ramp and waits until the queue has installed it. */
    private CommandId install(ResourceId group, RampRequest request) throws Exception {
        CommandId id = rig.enqueue(group, new RampSpec(request));
        assertThat(rig.queues.outcomes().awaitStarted(id, Duration.ofMinutes(5)).get().installed()).isTrue();
        return id;
    }

    private void assertCancelled(CommandId id, CancelReason reason) throws Exception {
        assertThat(rig.outcome(id)).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(reason));
    }

    private RampView ramp(ResourceId group) {
        return rig.queues.ledger().ramp(group).orElseThrow();
    }

    private List<JsonNode> bodies(String path) {
        return rig.kit.fake().requestsTo(path).stream().map(request -> MAPPER.readTree(request.body())).toList();
    }

    private void awaitCalls(String path, int count) throws Exception {
        rig.kit.fake().awaitRequestsTo(path, count);
        Eventually.await("the call's result to be taken", () -> ramp(Fx.ROOM_1).landsAtTick() != 0
            && !ramp(Fx.ROOM_1).pointInFlight());
    }

    @Test
    void theFirstCallOfARampOnLightsThatAreOffTurnsThemOnAtOnceAtTheStartLevel() throws Exception {
        roomOneIs(false);
        install(Fx.ROOM_1, linear(10, 60, 60_000));

        RigPump.advanceUntilRequests(rig, Duration.ZERO, ROOM_PATH, 1);
        awaitCalls(ROOM_PATH, 1);

        JsonNode body = bodies(ROOM_PATH).get(0);
        assertThat(body.path("on").path("on").asBoolean()).isTrue();
        assertThat(body.path("dimming").path("brightness").asDouble()).isEqualTo(10.0);
        assertThat(body.path("dynamics").path("duration").asInt()).isZero();
    }

    @Test
    void theSecondCallFollowsASecondLaterWithNoOnAndAOneSecondFade() throws Exception {
        roomOneIs(false);
        install(Fx.ROOM_1, linear(10, 60, 60_000));
        RigPump.advanceUntilRequests(rig, Duration.ZERO, ROOM_PATH, 1);
        awaitCalls(ROOM_PATH, 1);

        RigPump.advanceUntilRequests(rig, Duration.ofSeconds(1), ROOM_PATH, 2);

        JsonNode second = bodies(ROOM_PATH).get(1);
        assertThat(second.has("on")).as("the first call landed, so the lights are on").isFalse();
        assertThat(second.path("dynamics").path("duration").asInt()).isEqualTo(1000);
        double aim = second.path("dimming").path("brightness").asDouble();
        assertThat(aim).isBetween(10.0, 60.0).isGreaterThan(10.0);
    }

    @Test
    void aRampOnLightsThatAreAlreadyOnNeverSendsOn() throws Exception {
        roomOneIs(true);
        install(Fx.ROOM_1, linear(10, 60, 60_000));

        RigPump.advanceUntilRequests(rig, Duration.ZERO, ROOM_PATH, 1);
        awaitCalls(ROOM_PATH, 1);

        assertThat(bodies(ROOM_PATH).get(0).has("on")).isFalse();
    }

    @Test
    void aRampThatEndsAtZeroTurnsTheLightsOffWithAThreeSecondFade() throws Exception {
        roomOneIs(true);
        install(Fx.ROOM_1, linear(50, 0, 2_000));

        RigPump.advanceUntilRequests(rig, Duration.ZERO, ROOM_PATH, 1);
        awaitCalls(ROOM_PATH, 1);
        RigPump.advanceUntilRequests(rig, Duration.ofSeconds(1), ROOM_PATH, 2);
        awaitCalls(ROOM_PATH, 2);
        RigPump.advanceUntilRequests(rig, Duration.ofSeconds(1), ROOM_PATH, 3);

        assertThat(bodies(ROOM_PATH).get(2).toString())
            .isEqualTo("{\"on\":{\"on\":false},\"dynamics\":{\"duration\":3000}}");
    }

    @Test
    void deletingTheRampStopsItsCallsAndLeavesTheLightsWhereTheyWere() throws Exception {
        roomOneIs(true);
        CommandId id = install(Fx.ROOM_1, linear(10, 60, 60_000));
        RigPump.advanceUntilRequests(rig, Duration.ZERO, ROOM_PATH, 1);
        awaitCalls(ROOM_PATH, 1);

        assertThat(org.gregochr.home.platform.core.command.RampCommands.cancel(rig.queues, Fx.ROOM_1, null))
            .isInstanceOf(org.gregochr.home.platform.core.command.RampCommands.Cancellation.Cancelled.class);

        assertCancelled(id, CancelReason.DELETED);
        assertThat(rig.queues.ledger().ramp(Fx.ROOM_1)).isEmpty();
        rig.scheduler.advance(Duration.ofSeconds(5));
        assertThat(rig.kit.fake().requestsTo(ROOM_PATH)).as("no call follows the delete").hasSize(1);
    }

    @Test
    void anAllOffCancelsEveryRampBeforeItsOwnCall() throws Exception {
        roomOneIs(true);
        CommandId id = install(Fx.ROOM_1, linear(10, 60, 60_000));
        rig.kit.fake().serveAlways(HueRig.groupedPath(24), FakeBridge.json(200, HueRig.OK));

        CommandId off = rig.enqueue(org.gregochr.home.hue.catalogue.HueKinds.HOME, new AllOffSpec(null));

        assertThat(rig.outcome(off)).isInstanceOf(Outcome.Succeeded.class);
        assertCancelled(id, CancelReason.ALL_OFF);
        assertThat(rig.queues.ledger().ramp(Fx.ROOM_1)).isEmpty();
        assertThat(rig.kit.fake().requestsTo(ROOM_PATH)).isEmpty();
    }

    @Test
    void aLightingCommandOnAnOverlappingGroupCancelsTheRampOverridden() throws Exception {
        roomOneIs(true);
        CommandId id = install(Fx.ROOM_1, linear(10, 60, 60_000));
        rig.kit.fake().serveAlways(HueRig.groupedPath(21), FakeBridge.json(200, HueRig.OK));

        CommandId off = rig.enqueue(Fx.ZONE_A, new OffSpec(null));

        assertThat(rig.outcome(off)).isInstanceOf(Outcome.Succeeded.class);
        assertCancelled(id, CancelReason.OVERRIDDEN);
    }

    @Test
    void aLightingCommandAcceptedBeforeTheRampOnAnOverlappingGroupCancelsNothing() throws Exception {
        roomOneIs(true);
        CommandId id = install(Fx.ROOM_1, linear(10, 60, 60_000));
        rig.kit.fake().serveAlways(HueRig.groupedPath(21), FakeBridge.json(200, HueRig.OK));

        DirectRuns.run(rig, Fx.ZONE_A, new OffSpec(null), null, null);

        assertThat(rig.queues.ledger().ramp(Fx.ROOM_1)).as("the newer ramp stays").isPresent();
        assertThat(rig.queues.status(id).orElseThrow().outcome()).isNull();
    }

    @Test
    void aCommandOnAGroupThatSharesNoLightLeavesTheRampAlone() throws Exception {
        roomOneIs(true);
        install(Fx.ROOM_1, linear(10, 60, 60_000));

        CommandId off = rig.enqueue(Fx.ZONE_C, new OffSpec(null));

        assertThat(rig.outcome(off)).isInstanceOf(Outcome.Succeeded.class);
        assertThat(rig.queues.ledger().ramp(Fx.ROOM_1)).isPresent();
    }

    @Test
    void aRampPostedOnAnOverlappingGroupReplacesTheOlderOne() throws Exception {
        roomOneIs(true);
        CommandId older = install(Fx.ROOM_1, linear(10, 60, 60_000));

        install(Fx.ZONE_A, new RampRequest("z", Curve.LINEAR, 20.0, 70.0, null, null, 60_000, null, false));

        assertCancelled(older, CancelReason.REPLACED);
        assertThat(rig.queues.ledger().ramp(Fx.ZONE_A)).isPresent();
        assertThat(rig.queues.ledger().ramp(Fx.ROOM_1)).isEmpty();
    }

    @Test
    void noSecondRampIsIssuedWhileAnotherRampsCallHoldsTheBudgetAndItGoesOnceTheCallEnds() throws Exception {
        roomOneIs(true);
        install(Fx.ROOM_1, linear(10, 60, 60_000));
        rig.kit.fake().enqueueAt(ROOM_PATH, FakeBridge.holdUntil(release, FakeBridge.json(200, HueRig.OK)));
        RigPump.advanceUntilRequests(rig, Duration.ZERO, ROOM_PATH, 1);
        assertThat(ramp(Fx.ROOM_1).pointInFlight()).isTrue();

        install(Fx.ZONE_C, new RampRequest("c", Curve.LINEAR, 20.0, 70.0, null, null, 60_000, null, false));
        rig.scheduler.advance(Duration.ZERO);

        assertThat(rig.kit.fake().requestsTo(ZONE_C_PATH)).as("the budget is held by the room's call").isEmpty();
        release.countDown();
        Eventually.await("the room's call to end", () -> !ramp(Fx.ROOM_1).pointInFlight());
        RigPump.advanceUntilWaits(rig, Duration.ofMillis(250), 1);
        RigPump.advanceUntilRequests(rig, Duration.ofSeconds(1), ZONE_C_PATH, 1);
    }

    @Test
    void aPassThatFindsTheQueueLockBusyIssuesTheCallOnALaterPassWithoutTheClockMoving() throws Exception {
        roomOneIs(true);
        install(Fx.ROOM_1, linear(10, 60, 60_000));

        try (QueueLocks.Held ignored = QueueLocks.hold(rig.queues, Fx.ROOM_1)) {
            // The runner's pass finds the lock busy, hands the ramp no point and arms a retry a quarter of a second on.
            rig.scheduler.advance(Duration.ZERO);
            assertThat(rig.kit.fake().requestsTo(ROOM_PATH)).isEmpty();
        }

        RigPump.advanceUntilRequests(rig, Duration.ZERO, ROOM_PATH, 1);
    }

    @Test
    void aColourOnlyRampOnAGroupAtAnotherBrightnessIsNotCancelledByTheReportOfItsOwnColourChange() throws Exception {
        rig.service.cacheChanged(Fx.changed(data -> ((ObjectNode) Fx.find(data, 20).path("dimming"))
            .put("brightness", 80.0)));
        install(Fx.ROOM_1, new RampRequest("colour", Curve.LINEAR, 40.0, 40.0, 454, 250, 60_000, null, false));
        RigPump.advanceUntilRequests(rig, Duration.ZERO, ROOM_PATH, 1);
        awaitCalls(ROOM_PATH, 1);
        RigPump.advanceUntilRequests(rig, Duration.ofSeconds(1), ROOM_PATH, 2);
        awaitCalls(ROOM_PATH, 2);
        assertThat(bodies(ROOM_PATH)).as("the ramp sends colour and never brightness")
            .allSatisfy(body -> assertThat(body.has("dimming")).isFalse());

        rig.service.cacheChanged(Fx.changed(data -> {
            ((ObjectNode) Fx.find(data, 20).path("dimming")).put("brightness", 80.0);
            ((ObjectNode) Fx.find(data, 100)).putObject("color_temperature").put("mirek", 300)
                .put("mirek_valid", true);
        }));

        assertThat(ramp(Fx.ROOM_1).phase()).as("the colour report is the ramp's own, not an outside change")
            .isNotEqualTo(RampView.Phase.ENDING);
        assertThat(rig.queues.ledger().ramp(Fx.ROOM_1)).isPresent();
    }

    @Test
    void aRampBeyondTheLimitFailsConflictRampLimitAndOneOnTheSameGroupIsNotCounted() throws Exception {
        rig.close();
        rig = HueRig.ramping(1);
        rig.kit.fake().serveAlways(ROOM_PATH, FakeBridge.json(200, HueRig.OK));
        roomOneIs(true);
        install(Fx.ROOM_1, linear(10, 60, 60_000));

        Outcome refused = rig.outcome(rig.enqueue(Fx.ZONE_C, new RampSpec(linear(10, 60, 60_000))));
        assertThat(refused).isInstanceOf(Outcome.Failed.class);
        assertThat(((Outcome.Failed) refused).problem().extensions()).containsEntry("reason", "ramp-limit")
            .containsEntry("failedStep", "ramp/start");

        CommandId replacement = install(Fx.ROOM_1, new RampRequest("again", Curve.LINEAR, 20.0, 70.0, null, null,
            60_000, null, false));
        assertThat(rig.phase(replacement)).isEqualTo(CommandStatus.Phase.RUNNING);
    }

    @Test
    void aRampScheduledAnHourAheadDoesNotSlowARunningOne() throws Exception {
        roomOneIs(true);
        install(Fx.ROOM_1, linear(10, 60, 60_000));
        Instant inAnHour = rig.kit.clock().instant().plusSeconds(3600);
        install(Fx.ZONE_C, new RampRequest("c", Curve.LINEAR, 20.0, 70.0, null, null, 60_000, inAnHour, false));
        assertThat(ramp(Fx.ZONE_C).phase()).isEqualTo(RampView.Phase.SCHEDULED);

        RigPump.advanceUntilRequests(rig, Duration.ZERO, ROOM_PATH, 1);
        awaitCalls(ROOM_PATH, 1);
        RigPump.advanceUntilRequests(rig, Duration.ofSeconds(1), ROOM_PATH, 2);

        assertThat(bodies(ROOM_PATH).get(1).path("dynamics").path("duration").asInt())
            .as("one running ramp: a one second step").isEqualTo(1000);
    }

    @Test
    void aRampQueuedBehindASlowCommandStartsItsCurveWhenItWasAcceptedNotWhenItRuns() throws Exception {
        roomOneIs(true);
        rig.kit.fake().enqueueAt(ROOM_PATH, FakeBridge.holdUntil(release, FakeBridge.json(200, HueRig.OK)));
        rig.enqueue(Fx.ROOM_1, new OnSpec(null));
        rig.kit.fake().awaitRequestsTo(ROOM_PATH, 1);
        long acceptedTick = rig.kit.clock().ticker().getAsLong();
        Instant acceptedAt = rig.kit.clock().instant();
        CommandId id = rig.enqueue(Fx.ROOM_1, new RampSpec(new RampRequest("k", Curve.LINEAR, 10.0, 60.0, null, null,
            60_000, null, false, acceptedAt)));

        rig.kit.clock().advance(Duration.ofSeconds(20));
        release.countDown();
        assertThat(rig.queues.outcomes().awaitStarted(id, Duration.ofMinutes(5)).get().installed()).isTrue();

        assertThat(ramp(Fx.ROOM_1).startTick()).as("the curve began at acceptance").isEqualTo(acceptedTick);
        assertThat(ramp(Fx.ROOM_1).startAt()).isEqualTo(acceptedAt);
    }

    @Test
    void theEndThatTheBridgeRefusesIsRetriedUntilSixtySecondsAfterTheEndAndThenFailsTheRamp() throws Exception {
        roomOneIs(true);
        CommandId id = install(Fx.ROOM_1, linear(10, 60, 2_000));
        RigPump.advanceUntilRequests(rig, Duration.ZERO, ROOM_PATH, 1);
        awaitCalls(ROOM_PATH, 1);
        RigPump.advanceUntilRequests(rig, Duration.ofSeconds(1), ROOM_PATH, 2);
        awaitCalls(ROOM_PATH, 2);
        for (int refused = 0; refused < 100; refused++) {
            rig.kit.fake().enqueueAt(ROOM_PATH, FakeBridge.json(400, "{\"errors\":[{\"description\":\"refused\"}]}"));
        }
        RigPump.advanceUntilRequests(rig, Duration.ofSeconds(1), ROOM_PATH, 3);
        awaitRefusals(1);

        // A retry is due a quarter of a second after the verdict of the one before, and the limiter spaces calls by a
        // second, so a step of a second makes exactly one retry, whose verdict is taken before the next step.
        int retries = 60;
        for (int retry = 1; retry <= retries; retry++) {
            RigPump.advanceUntilRequests(rig, Duration.ofSeconds(1), ROOM_PATH, 3 + retry);
            awaitRefusals(1 + retry);
            assertThat(rig.queues.status(id).orElseThrow().terminal()).as("retry %d, %d s after the end", retry,
                retry).isFalse();
        }

        rig.scheduler.advance(Duration.ofSeconds(1));
        Eventually.await("the ramp to fail, past the grace, with no more calls", () -> {
            rig.scheduler.advance(Duration.ZERO);
            return rig.queues.status(id).orElseThrow().terminal();
        });

        assertThat(rig.outcome(id)).as("61 s after the end").isInstanceOf(Outcome.Failed.class);
        assertThat(rig.kit.fake().requestsTo(ROOM_PATH)).as("none past the grace").hasSize(3 + retries);
        Eventually.await("the failed ramp to leave its group", () -> rig.queues.ledger().ramp(Fx.ROOM_1).isEmpty());
    }

    /**
     * Waits until the ramp has taken the verdict of its {@code count}th refused end, and still has it: the published
     * ramp is the one signal that is set only after the verdict, so a ramp that was failed instead has no ramp to
     * show and the wait fails, whatever the thread schedule.
     */
    private void awaitRefusals(int count) {
        Eventually.await(count + " refused ends to be taken and the ramp still there",
            () -> rig.queues.ledger().ramp(Fx.ROOM_1)
                .map(view -> view.failures() == count && !view.pointInFlight()).orElse(false));
    }

    @Test
    void aHoldQueuedBehindARunningPointIsDroppedByALaterCommandAndNeverRuns() throws Exception {
        roomOneIs(true);
        CommandId id = install(Fx.ROOM_1, linear(10, 60, 60_000));
        RigPump.advanceUntilRequests(rig, Duration.ZERO, ROOM_PATH, 1);
        awaitCalls(ROOM_PATH, 1);
        rig.kit.fake().enqueueAt(ROOM_PATH, FakeBridge.holdUntil(release, FakeBridge.json(200, HueRig.OK)));
        RigPump.advanceUntilRequests(rig, Duration.ofSeconds(1), ROOM_PATH, 2);

        assertThat(org.gregochr.home.platform.core.command.RampCommands.cancel(rig.queues, Fx.ROOM_1, null))
            .isInstanceOf(org.gregochr.home.platform.core.command.RampCommands.Cancellation.Cancelled.class);
        CommandId later = rig.enqueue(Fx.ROOM_1, new OffSpec(null));
        release.countDown();
        RigPump.advanceUntilRequests(rig, Duration.ofSeconds(2), ROOM_PATH, 3);

        assertThat(rig.outcome(later)).isInstanceOf(Outcome.Succeeded.class);
        assertCancelled(id, CancelReason.DELETED);
        assertThat(rig.kit.fake().requestsTo(ROOM_PATH)).as("two ramp calls and the later command, and no hold")
            .hasSize(3);
    }
}
