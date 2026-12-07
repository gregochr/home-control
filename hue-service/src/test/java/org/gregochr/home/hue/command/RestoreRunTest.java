package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.bridge.LogCapture;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.node.ObjectNode;

/**
 * A restore against the fake bridge: what it sends each light, in what order, how long each fade is, and what it does
 * when a light fails, is gone, or the bridge is busy. The limiter's spacing is in {@link RestoreLimiterTest}.
 */
class RestoreRunTest extends RestoreTestBase {

    private static final String LIGHT_1 = "{\"on\":{\"on\":true},\"dimming\":{\"brightness\":80.0},";
    private static final String OFF_BODY = "{\"on\":{\"on\":false},";
    private static final String GRADIENT = "\"gradient\":{\"points\":[{\"color\":{\"xy\":{\"x\":0.3,\"y\":0.3}}},"
        + "{\"color\":{\"xy\":{\"x\":0.4,\"y\":0.35}}},{\"color\":{\"xy\":{\"x\":0.5,\"y\":0.4}}}],"
        + "\"mode\":\"interpolated_palette\"},";

    private Outcome restore(ResourceId group, int length) throws Exception {
        return run(group, new RestoreSpec(length), null);
    }

    @Test
    void snapshotThenRestoreSendsEachLightItsOwnValuesInKeyOrderWithTheSameDuration() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ROOM_1, AS_IS);

        assertThat(restore(Fx.ROOM_1, LENGTH)).isEqualTo(new Outcome.Succeeded(false, null));

        assertThat(lightPutPaths()).containsExactly(HueRig.lightPath(100), HueRig.lightPath(101),
            HueRig.lightPath(102), HueRig.lightPath(103));
        assertThat(lightPuts()).extracting(FakeBridge.Recorded::body).containsExactly(
            LIGHT_1 + duration(LENGTH) + "}",
            OFF_BODY + duration(LENGTH) + "}",
            "{\"on\":{\"on\":true},\"dimming\":{\"brightness\":78.0}," + duration(LENGTH) + "}",
            OFF_BODY + duration(LENGTH) + "}");
    }

    @Test
    void aLightThatWasOffEndsOffAndIsNotGivenABrightnessOrAColour() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ROOM_1, AS_IS);
        restore(Fx.ROOM_1, LENGTH);
        FakeBridge.Recorded wasOff = lightPuts().get(3);
        assertThat(wasOff.path()).isEqualTo(HueRig.lightPath(103));
        assertThat(wasOff.body()).isEqualTo(OFF_BODY + duration(LENGTH) + "}");
    }

    @Test
    void aLightWhoseMirekIsValidIsRestoredByMirekAloneAndNotByItsGradient() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ZONE_C, AS_IS);
        restore(Fx.ZONE_C, LENGTH);
        assertThat(lightPuts().get(0).path()).isEqualTo(HueRig.lightPath(104));
        assertThat(lightPuts().get(0).body()).isEqualTo("{\"on\":{\"on\":true},\"dimming\":{\"brightness\":76.0},"
            + "\"color_temperature\":{\"mirek\":300}," + duration(LENGTH) + "}");
    }

    @Test
    void aLightWhoseMirekIsNotValidIsRestoredByItsGradientAndNotItsXyColour() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ZONE_C, light(104, "color_temperature", "mirek_valid", false));
        restore(Fx.ZONE_C, LENGTH);
        assertThat(lightPuts().get(0).body()).isEqualTo("{\"on\":{\"on\":true},\"dimming\":{\"brightness\":76.0},"
            + GRADIENT + duration(LENGTH) + "}");
    }

    @Test
    void aLightThatShowedNoColourIsPutBackWithNoColour() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ROOM_1, AS_IS);
        restore(Fx.ROOM_1, LENGTH);
        assertThat(lightPuts().get(2).body()).doesNotContain("color");
    }

    @Test
    void aRunningEffectIsCapturedAsItsStatusAndWrittenBackAsTheEffect() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ZONE_C, all(light(105, "on", "on", true), light(105, "effects", "status", "candle")));
        restore(Fx.ZONE_C, LENGTH);
        FakeBridge.Recorded effects = lightPuts().get(1);
        assertThat(effects.path()).isEqualTo(HueRig.lightPath(105));
        assertThat(effects.body()).isEqualTo("{\"on\":{\"on\":true},\"dimming\":{\"brightness\":75.0},"
            + "\"color\":{\"xy\":{\"x\":0.35,\"y\":0.36}},\"effects\":{\"effect\":\"candle\"}," + duration(LENGTH)
            + "}");
    }

    @Test
    void aLightWithEffectsThatWasRunningNoneIsPutBackWithNoEffect() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ZONE_C, light(105, "on", "on", true));
        restore(Fx.ZONE_C, LENGTH);
        assertThat(lightPuts().get(1).body()).contains("\"effects\":{\"effect\":\"no_effect\"}");
    }

    @Test
    void aLightWithNoEffectsIsNeverSentAnEffect() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ZONE_C, AS_IS);
        restore(Fx.ZONE_C, LENGTH);
        assertThat(lightPuts().get(0).body()).doesNotContain("effect");
    }

    @Test
    void nothingReadOnlyIsEverSent() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ZONE_C, all(light(105, "on", "on", true), light(105, "effects", "status", "fireplace")));
        restore(Fx.ZONE_C, LENGTH);
        assertThat(lightPuts()).hasSize(2).allSatisfy(put -> assertThat(put.body()).doesNotContain(
            "points_capable", "pixel_count", "status_values", "effect_values", "mirek_schema", "gamut",
            "min_dim_level", "mirek_valid", "metadata", "owner"));
    }

    @Test
    void aLightWithNoDimmingSwitchesFirstWithOnAndNothingElse() throws Exception {
        acceptEveryLight();
        // Light 2 (off) and light 3 (on) have no dimming.
        snapshotOf(Fx.ROOM_1, data -> {
            ((ObjectNode) Fx.find(data, 101)).remove("dimming");
            ((ObjectNode) Fx.find(data, 102)).remove("dimming");
        });

        restore(Fx.ROOM_1, LENGTH);

        assertThat(lightPutPaths()).containsExactly(HueRig.lightPath(101), HueRig.lightPath(102),
            HueRig.lightPath(100), HueRig.lightPath(103));
        assertThat(lightPuts().get(0).body()).isEqualTo("{\"on\":{\"on\":false}}");
        assertThat(lightPuts().get(1).body()).isEqualTo("{\"on\":{\"on\":true}}");
    }

    @Test
    void theFadeEndsAtTheEndTimeSoALongerWaitInTheQueueShortensIt() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ZONE_A, AS_IS);
        Instant accepted = rig.kit.clock().instant();
        rig.kit.clock().advance(Duration.ofMillis(4_000));

        DirectRuns.runEnqueued(rig, Fx.ZONE_A, new RestoreSpec(LENGTH), accepted, null, null);

        assertThat(lightPuts()).hasSize(2).allSatisfy(put -> assertThat(put.body()).endsWith(duration(6_000) + "}"));
    }

    @Test
    void aRestoreRunAfterItsEndTimeAppliesTheSnapshotAtOnce() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ZONE_A, AS_IS);
        Instant accepted = rig.kit.clock().instant();
        rig.kit.clock().advance(Duration.ofMillis(LENGTH + 1));

        DirectRuns.runEnqueued(rig, Fx.ZONE_A, new RestoreSpec(LENGTH), accepted, null, null);

        assertThat(lightPuts()).hasSize(2).allSatisfy(put -> assertThat(put.body()).endsWith(duration(0) + "}"));
    }

    @Test
    void aFadeLongerThanTheBridgesMaximumIsCappedAtTheMaximum() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ZONE_A, AS_IS);

        restore(Fx.ZONE_A, Integer.MAX_VALUE);

        assertThat(lightPuts()).hasSize(2).allSatisfy(put -> assertThat(put.body())
            .endsWith(duration(Validation.MAX_TRANSITION_MS) + "}"));
    }

    @Test
    void aRestoreWithNoSnapshotFailsConflictNoSnapshotAndMakesNoCall() throws Exception {
        Problem problem = problem(restore(Fx.ROOM_1, LENGTH));
        assertThat(problem.type()).isEqualTo(ProblemType.CONFLICT);
        assertThat(problem.extensions()).containsEntry("reason", "no-snapshot");
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    @Test
    void aSnapshotOfAnotherGroupIsNoSnapshotForThisOne() throws Exception {
        snapshotOf(Fx.ZONE_A, AS_IS);
        assertThat(problem(restore(Fx.ZONE_B, LENGTH)).extensions()).containsEntry("reason", "no-snapshot");
    }

    @Test
    void theSnapshotIsKeptSoASecondRestoreWorksToo() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ZONE_A, AS_IS);
        assertThat(restore(Fx.ZONE_A, LENGTH)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(restore(Fx.ZONE_A, LENGTH)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(lightPuts()).hasSize(4);
    }

    @Test
    void aNewSnapshotReplacesTheOldOneWholesale() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ZONE_A, AS_IS);
        snapshotOf(Fx.ZONE_A, all(light(100, "dimming", "brightness", 10.0), light(104, "on", "on", false)));

        restore(Fx.ZONE_A, LENGTH);

        assertThat(lightPuts().get(0).body()).startsWith("{\"on\":{\"on\":true},\"dimming\":{\"brightness\":10.0}");
        assertThat(lightPuts().get(1).body()).isEqualTo(OFF_BODY + duration(LENGTH) + "}");
    }

    @Test
    void aSnapshotKeepsOnlyTheLightsOfItsGroup() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ZONE_B, AS_IS);
        restore(Fx.ZONE_B, LENGTH);
        assertThat(lightPutPaths()).containsExactly(HueRig.lightPath(103), HueRig.lightPath(105));
    }

    @Test
    void aLightThatLeftTheGroupSinceTheSnapshotIsSkippedAndLoggedAtDebugWithoutAName() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ROOM_1, AS_IS);
        rig.service.cacheChanged(Fx.changed(Fx.remove(203)));

        try (LogCapture log = LogCapture.of(RestoreRunner.class)) {
            assertThat(restore(Fx.ROOM_1, LENGTH)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(log.events()).hasSize(1).allSatisfy(event -> {
                assertThat(event.getLevel().toString()).isEqualTo("DEBUG");
                assertThat(event.getFormattedMessage()).contains("left").doesNotContain("Light 4", "light_4",
                    "00000000-0000");
            });
        }
        assertThat(lightPutPaths()).containsExactly(HueRig.lightPath(100), HueRig.lightPath(101),
            HueRig.lightPath(102));
    }

    // ---- failures ----

    @Test
    void aLightThatFailsInTheMiddleStillLetsTheRestBeSentAndTheOutcomeNamesTheFirstFailure() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ROOM_1, AS_IS);
        rig.kit.fake().enqueueAt(HueRig.lightPath(101), FakeBridge.json(400,
            "{\"errors\":[{\"description\":\"bad light\"}],\"data\":[]}"));
        rig.kit.fake().enqueueAt(HueRig.lightPath(102), FakeBridge.json(500, "{\"errors\":[],\"data\":[]}"));

        Problem problem = problem(restore(Fx.ROOM_1, LENGTH));

        assertThat(problem.type()).isEqualTo(ProblemType.INVALID_REQUEST);
        assertThat(problem.detail()).contains("bad light");
        assertThat(problem.extensions()).containsEntry("failedStep", "light/light_2");
        assertThat(lightPutPaths()).as("the rest were still sent").containsExactly(HueRig.lightPath(100),
            HueRig.lightPath(101), HueRig.lightPath(102), HueRig.lightPath(103));
    }

    @Test
    void aFailedRestoreClearsTheSettlingOfItsOwnGroup() throws Exception {
        acceptEveryLight();
        rig.kit.fake().enqueue(FakeBridge.json(200, HueRig.OK));
        assertThat(rig.outcome(rig.enqueue(Fx.ZONE_C, new OffSpec(null)))).isInstanceOf(Outcome.Succeeded.class);
        assertThat(rig.store.get(Fx.ZONE_C).desired()).containsEntry("lighting", Lighting.ofOn(false));
        snapshotOf(Fx.ZONE_C, AS_IS);
        rig.kit.fake().enqueueAt(HueRig.lightPath(104), FakeBridge.json(400, "{\"errors\":[],\"data\":[]}"));

        assertThat(restore(Fx.ZONE_C, LENGTH)).isInstanceOf(Outcome.Failed.class);

        assertThat(rig.store.get(Fx.ZONE_C).desired()).isNull();
    }

    @Test
    void aSuccessfulRestoreClearsTheSettlingOfAGroupThatSharesALightWithIt() throws Exception {
        acceptEveryLight();
        rig.kit.fake().enqueue(FakeBridge.json(200, HueRig.OK));
        rig.outcome(rig.enqueue(Fx.ZONE_C, new OffSpec(null)));
        assertThat(rig.store.get(Fx.ZONE_C).desired()).as("before: zone C is settling on off")
            .containsEntry("lighting", Lighting.ofOn(false));
        snapshotOf(Fx.ZONE_A, AS_IS);

        assertThat(restore(Fx.ZONE_A, LENGTH)).isEqualTo(new Outcome.Succeeded(false, null));

        assertThat(rig.store.get(Fx.ZONE_C).desired()).as("zone C shares light 5 with zone A").isNull();
    }

    @Test
    void aSuccessfulRestoreKeepsTheSettlingOfAGroupThatSharesNoLightWithIt() throws Exception {
        acceptEveryLight();
        rig.kit.fake().enqueue(FakeBridge.json(200, HueRig.OK));
        rig.outcome(rig.enqueue(Fx.ZONE_B, new OnSpec(null)));
        assertThat(rig.store.get(Fx.ZONE_B).desired()).as("before: zone B is settling on on")
            .containsEntry("lighting", Lighting.ofOn(true));
        snapshotOf(Fx.ZONE_A, AS_IS);

        assertThat(restore(Fx.ZONE_A, LENGTH)).isEqualTo(new Outcome.Succeeded(false, null));

        assertThat(rig.store.get(Fx.ZONE_B).desired()).as("zone B shares no light with zone A")
            .containsEntry("lighting", Lighting.ofOn(true));
    }

    @Test
    void aRestoreOfAGroupThatLeftTheBridgeFailsUnknownWithNoCall() throws Exception {
        snapshotOf(Fx.ZONE_A, AS_IS);
        rig.service.cacheChanged(Fx.changed(Fx.remove(11)));
        assertThat(problem(restore(Fx.ZONE_A, LENGTH)).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(lightPuts()).isEmpty();
    }

    @Test
    void aRestoreOfAGroupWithNoGroupedLightStillWorksBecauseItNeedsOnlyItsLights() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ROOM_1, AS_IS);
        rig.service.cacheChanged(Fx.changed(Fx.remove(20)));
        assertThat(restore(Fx.ROOM_1, LENGTH)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(lightPuts()).hasSize(4);
    }

    // ---- 429 ----

    @Test
    void aLightsRateLimitIsRetriedFromThatLightsFirstAttemptNotFromEnqueueAndTheRetryHasTheShorterFade()
            throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ROOM_1, AS_IS);
        Instant accepted = rig.kit.clock().instant();
        rig.kit.clock().advance(Duration.ofSeconds(10));
        rig.kit.fake().enqueueAt(HueRig.lightPath(100), FakeBridge.json(429, ""));

        Future<Outcome.Executed> call = DirectRuns.async(() -> DirectRuns.runEnqueued(rig, Fx.ROOM_1,
            new RestoreSpec(60_000), accepted, null, null));
        rig.kit.awaitWaits(1);
        rig.kit.clock().advance(Duration.ofMillis(250));

        assertThat(call.get(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS))
            .isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(rig.kit.fake().requestsTo(HueRig.lightPath(100))).extracting(FakeBridge.Recorded::body)
            .containsExactly(LIGHT_1 + duration(50_000) + "}", LIGHT_1 + duration(49_750) + "}");
    }

    @Test
    void aLightThatIsRateLimitedForGoodFailsRateLimitedAndTheRestAreStillSent() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ROOM_1, AS_IS);
        rig.kit.fake().serveAlways(HueRig.lightPath(100), FakeBridge.json(429, ""));

        Future<Outcome> call = DirectRuns.async(() -> run(Fx.ROOM_1, new RestoreSpec(LENGTH), null));
        long wait = 250;
        for (int attempt = 1; attempt <= 4; attempt++) {
            rig.kit.fake().awaitRequestsTo(HueRig.lightPath(100), attempt);
            rig.kit.awaitWaits(attempt);
            rig.kit.clock().advance(Duration.ofMillis(wait));
            wait *= 2;
        }

        Problem problem = problem(call.get(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS));
        assertThat(problem.type()).isEqualTo(ProblemType.RATE_LIMITED);
        assertThat(problem.extensions()).containsEntry("failedStep", "light/light_1");
        assertThat(rig.kit.fake().requestsTo(HueRig.lightPath(100))).hasSize(5);
        assertThat(lightPutPaths().subList(5, 8)).containsExactly(HueRig.lightPath(101), HueRig.lightPath(102),
            HueRig.lightPath(103));
    }

    @Test
    void throughTheQueueARestoreIsTheSameCommand() throws Exception {
        acceptEveryLight();
        rig.kit.fake().enqueueAt(HueRig.LIGHTS, FakeBridge.json(200, lightsRead(AS_IS)));
        CommandId snapshot = rig.enqueue(Fx.ZONE_A, new SnapshotSpec());
        CommandId restore = rig.enqueue(Fx.ZONE_A, new RestoreSpec(LENGTH));
        assertThat(rig.outcome(snapshot)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(rig.outcome(restore)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(lightPuts()).hasSize(2);
    }
}
