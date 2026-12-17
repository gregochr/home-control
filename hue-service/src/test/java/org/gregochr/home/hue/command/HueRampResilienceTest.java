package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.testing.Eventually;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Ramps over a bridge that fails, shares its budget or goes offline, through the real queues, on manual time. */
class HueRampResilienceTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String ROOM_PATH = HueRig.groupedPath(20);
    private static final String ZONE_C_PATH = HueRig.groupedPath(23);
    private static final String REFUSED = "{\"errors\":[{\"description\":\"refused\"}],\"data\":[]}";

    private HueRig rig;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.ramping();
        rig.kit.fake().serveAlways(ROOM_PATH, FakeBridge.json(200, HueRig.OK));
        rig.kit.fake().serveAlways(ZONE_C_PATH, FakeBridge.json(200, HueRig.OK));
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private static RampRequest linear(double from, double to, long durationMs) {
        return new RampRequest("k", Curve.LINEAR, from, to, null, null, durationMs, null, false);
    }

    private void roomOneIs(boolean on) {
        rig.service.cacheChanged(Fx.changed(data -> ((ObjectNode) Fx.find(data, 20).path("on")).put("on", on)));
    }

    private CommandId install(ResourceId group, RampRequest request) throws Exception {
        CommandId id = rig.enqueue(group, new RampSpec(request));
        assertThat(rig.queues.outcomes().awaitStarted(id, Duration.ofMinutes(5)).get().installed()).isTrue();
        return id;
    }

    private RampView ramp(ResourceId group) {
        return rig.queues.ledger().ramp(group).orElseThrow();
    }

    private List<JsonNode> bodies(String path) {
        return rig.kit.fake().requestsTo(path).stream().map(request -> MAPPER.readTree(request.body())).toList();
    }

    private void awaitResult(ResourceId group, String path, int requests)
            throws Exception {
        rig.kit.fake().awaitRequestsTo(path, requests);
        Eventually.await("the call's result to be taken", () -> !ramp(group).pointInFlight());
    }

    @Test
    void aRampWhoseFirstCallFailedAndWhoseSecondWasNotIssuedStillCarriesOnOnTheThirdUntilOneLands()
            throws Exception {
        roomOneIs(false);
        install(Fx.ROOM_1, linear(10, 60, 60_000));
        rig.kit.fake().enqueueAt(ROOM_PATH, FakeBridge.json(200, REFUSED));
        RigPump.advanceUntilRequests(rig, Duration.ZERO, ROOM_PATH, 1);
        awaitResult(Fx.ROOM_1, ROOM_PATH, 1);
        assertThat(ramp(Fx.ROOM_1).failures()).isEqualTo(1);
        CommandId other = new CommandId(UUID.randomUUID());
        assertThat(rig.pacer.tryHold(other)).isTrue();

        rig.scheduler.advance(Duration.ofSeconds(2));
        assertThat(rig.kit.fake().requestsTo(ROOM_PATH)).as("the budget is another ramp's: nothing is sent").hasSize(1);
        rig.pacer.release(other);
        RigPump.advanceUntilRequests(rig, Duration.ofSeconds(1), ROOM_PATH, 2);
        awaitResult(Fx.ROOM_1, ROOM_PATH, 2);
        RigPump.advanceUntilRequests(rig, Duration.ofSeconds(1), ROOM_PATH, 3);
        awaitResult(Fx.ROOM_1, ROOM_PATH, 3);

        assertThat(bodies(ROOM_PATH).get(0).path("on").path("on").asBoolean()).isTrue();
        assertThat(bodies(ROOM_PATH).get(1).path("on").path("on").asBoolean()).as("the first never landed").isTrue();
        assertThat(bodies(ROOM_PATH).get(2).has("on")).as("the second landed").isFalse();
    }

    @Test
    void aRampOnABridgeThatIsOfflineSendsNothingAndCatchesUpOntoTheCurveWhenItReturns() throws Exception {
        roomOneIs(true);
        install(Fx.ROOM_1, linear(10, 60, 60_000));
        rig.service.online(false);

        rig.scheduler.advance(Duration.ofSeconds(30));
        assertThat(rig.kit.fake().requestsTo(ROOM_PATH)).as("no traffic while offline").isEmpty();
        rig.service.online(true);
        RigPump.advanceUntilRequests(rig, Duration.ofSeconds(5), ROOM_PATH, 1);
        awaitResult(Fx.ROOM_1, ROOM_PATH, 1);

        assertThat(rig.kit.fake().requestsTo(ROOM_PATH)).as("caught up, not replayed").hasSize(1);
        assertThat(bodies(ROOM_PATH).get(0).path("dimming").path("brightness").asDouble())
            .as("on the curve at 30 s, not at the start").isGreaterThan(10.0 + 50.0 * 30 / 60);
    }

    @Test
    void theSecondOfTwoIndependentRampsWaitsAFullSlotAfterTheFirstsCall() throws Exception {
        roomOneIs(true);
        install(Fx.ROOM_1, linear(10, 60, 600_000));
        install(Fx.ZONE_C, new RampRequest("c", Curve.LINEAR, 20.0, 70.0, null, null, 600_000, null, false));

        RigPump.advanceUntilRequests(rig, Duration.ZERO, ROOM_PATH, 1);
        awaitResult(Fx.ROOM_1, ROOM_PATH, 1);
        RigPump.advanceUntilWaits(rig, Duration.ofMillis(250), 1);

        assertThat(rig.kit.fake().requests()).as("the other ramp's call waits for the slot").hasSize(1);
        RigPump.advanceUntilRequests(rig, Duration.ofMillis(750), ZONE_C_PATH, 1);
        assertThat(rig.kit.fake().requestsTo(ROOM_PATH)).hasSize(1);
        assertThat(rig.kit.fake().requestsTo(ZONE_C_PATH)).hasSize(1);
    }
}
