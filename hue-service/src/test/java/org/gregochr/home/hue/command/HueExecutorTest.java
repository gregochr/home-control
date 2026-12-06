package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.bridge.LogCapture;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.DeviceSink;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.hue.catalogue.Pins;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The executor against the fake bridge: the exact PUT it makes for each command and what each answer comes to. */
class HueExecutorTest {

    private static final Lighting ON = Lighting.ofOn(true);
    private static final Lighting OFF = Lighting.ofOn(false);

    private HueRig rig;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.running(Duration.ofSeconds(20));
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private Outcome run(ResourceId resource, HueSpec spec, Object target) throws Exception {
        return rig.run(resource, spec, null, target);
    }

    private FakeBridge.Recorded onlyRequest() {
        assertThat(rig.kit.fake().requests()).hasSize(1);
        return rig.kit.fake().requests().get(0);
    }

    private void putAnswers(FakeBridge.Reply... replies) {
        rig.kit.fake().enqueue(replies);
    }

    private static Problem problem(Outcome outcome) {
        assertThat(outcome).isInstanceOf(Outcome.Failed.class);
        return ((Outcome.Failed) outcome).problem();
    }

    // ---- exact PUT bodies ----

    @Test
    void onPutsOnWithTheTransitionToTheGroupsGroupedLight() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK));
        assertThat(run(Fx.ROOM_1, new OnSpec(400), ON)).isEqualTo(new Outcome.Succeeded(false, null));
        FakeBridge.Recorded request = onlyRequest();
        assertThat(request.method()).isEqualTo("PUT");
        assertThat(request.path()).isEqualTo(HueRig.groupedPath(20));
        assertThat(request.body()).isEqualTo("{\"on\":{\"on\":true},\"dynamics\":{\"duration\":400}}");
    }

    @Test
    void onWithNoTransitionPutsNoDuration() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK));
        run(Fx.ZONE_A, new OnSpec(null), ON);
        assertThat(onlyRequest().path()).isEqualTo(HueRig.groupedPath(21));
        assertThat(onlyRequest().body()).isEqualTo("{\"on\":{\"on\":true}}");
    }

    @Test
    void offPutsOff() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK));
        run(Fx.ZONE_B, new OffSpec(0), OFF);
        assertThat(onlyRequest().path()).isEqualTo(HueRig.groupedPath(22));
        assertThat(onlyRequest().body()).isEqualTo("{\"on\":{\"on\":false},\"dynamics\":{\"duration\":0}}");
    }

    @Test
    void aToggleToOffPutsOffAndAToggleToOnPutsOn() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK), FakeBridge.json(200, HueRig.OK));
        run(Fx.ROOM_1, new ToggleSpec(null), OFF);
        run(Fx.ROOM_1, new ToggleSpec(1000), ON);
        List<FakeBridge.Recorded> requests = rig.kit.fake().requests();
        assertThat(requests.get(0).body()).isEqualTo("{\"on\":{\"on\":false}}");
        assertThat(requests.get(1).body()).isEqualTo("{\"on\":{\"on\":true},\"dynamics\":{\"duration\":1000}}");
    }

    @Test
    void lightPutsBrightnessAndMirekAndImpliesOn() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK), FakeBridge.json(200, HueRig.OK), FakeBridge.json(200, HueRig.OK));
        run(Fx.ROOM_1, new LightSpec(null, 40.5, 300, 2000), null);
        run(Fx.ROOM_1, new LightSpec(null, 10.0, null, null), null);
        run(Fx.ROOM_1, new LightSpec(true, null, null, null), null);
        List<FakeBridge.Recorded> requests = rig.kit.fake().requests();
        assertThat(requests.get(0).body()).isEqualTo("{\"on\":{\"on\":true},\"dimming\":{\"brightness\":40.5},"
            + "\"color_temperature\":{\"mirek\":300},\"dynamics\":{\"duration\":2000}}");
        assertThat(requests.get(1).body()).isEqualTo("{\"on\":{\"on\":true},\"dimming\":{\"brightness\":10.0}}");
        assertThat(requests.get(2).body()).isEqualTo("{\"on\":{\"on\":true}}");
    }

    @Test
    void lightWithOnlyAMirekImpliesOnToo() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK));
        run(Fx.ROOM_1, new LightSpec(null, null, 153, null), null);
        assertThat(onlyRequest().body()).isEqualTo("{\"on\":{\"on\":true},\"color_temperature\":{\"mirek\":153}}");
    }

    @Test
    void recallPutsTheActionToTheSceneForEachMode() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK), FakeBridge.json(200, HueRig.OK),
            FakeBridge.json(200, HueRig.OK));
        ResourceKey scene = ResourceKey.of("room_1_scene_1");
        run(Fx.ROOM_1, new RecallSpec(scene, RecallMode.ACTIVE, null, null), null);
        run(Fx.ROOM_1, new RecallSpec(scene, RecallMode.STATIC, 80.0, 1500), null);
        run(Fx.ROOM_1, new RecallSpec(scene, RecallMode.DYNAMIC, null, 500), null);
        List<FakeBridge.Recorded> requests = rig.kit.fake().requests();
        assertThat(requests).allSatisfy(request -> assertThat(request.method()).isEqualTo("PUT"));
        assertThat(requests).extracting(FakeBridge.Recorded::path).containsOnly(HueRig.scenePath(301));
        assertThat(requests.get(0).body()).isEqualTo("{\"recall\":{\"action\":\"active\"}}");
        assertThat(requests.get(1).body()).isEqualTo("{\"recall\":{\"action\":\"static\",\"duration\":1500,"
            + "\"dimming\":{\"brightness\":80.0}}}");
        assertThat(requests.get(2).body()).isEqualTo("{\"recall\":{\"action\":\"dynamic_palette\",\"duration\":500}}");
    }

    @Test
    void aRecallOfASceneOfAnotherGroupFailsAsUnknownWithNoCall() throws Exception {
        Outcome outcome = run(Fx.ZONE_A, new RecallSpec(ResourceKey.of("room_1_scene_1"), RecallMode.ACTIVE, null,
            null), null);
        assertThat(problem(outcome).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    @Test
    void aRecallOfAnUnknownSceneFailsAsUnknownWithNoCall() throws Exception {
        Outcome outcome = run(Fx.ROOM_1, new RecallSpec(ResourceKey.of("nope"), RecallMode.ACTIVE, null, null),
            null);
        assertThat(problem(outcome).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    @Test
    void aGroupThatIsNoLongerInTheCatalogueFailsAsUnknownWithNoCall() throws Exception {
        rig.service.cacheChanged(Fx.changed(Fx.remove(11)));
        assertThat(problem(run(Fx.ZONE_A, new OnSpec(null), ON)).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    @Test
    void aGroupWithNoGroupedLightFailsAsADeviceError() throws Exception {
        rig.service.cacheChanged(Fx.changed(Fx.remove(20)));
        assertThat(problem(run(Fx.ROOM_1, new OnSpec(null), ON)).type()).isEqualTo(ProblemType.DEVICE_ERROR);
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    // ---- what each answer comes to ----

    @Test
    void errorsInA200AnswerAreADeviceErrorWithTheDescription() throws Exception {
        putAnswers(FakeBridge.json(200, "{\"errors\":[{\"description\":\"device is unreachable\"}],\"data\":[]}"));
        Problem problem = problem(run(Fx.ROOM_1, new OnSpec(null), ON));
        assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_ERROR);
        assertThat(problem.detail()).contains("device is unreachable");
        assertThat(rig.refreshes.get()).isZero();
    }

    @Test
    void a404MakesTheCommandUnknownAndAsksForAReconcile() throws Exception {
        putAnswers(FakeBridge.json(404, "{\"errors\":[{\"description\":\"resource not found\"}],\"data\":[]}"));
        assertThat(problem(run(Fx.ROOM_1, new OnSpec(null), ON)).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.refreshes.get()).isEqualTo(1);
    }

    @Test
    void a400IsAnInvalidRequestWithTheBridgesWords() throws Exception {
        putAnswers(FakeBridge.json(400, "{\"errors\":[{\"description\":\"invalid brightness\"}],\"data\":[]}"));
        Problem problem = problem(run(Fx.ROOM_1, new OnSpec(null), ON));
        assertThat(problem.type()).isEqualTo(ProblemType.INVALID_REQUEST);
        assertThat(problem.detail()).contains("invalid brightness");
    }

    @Test
    void a401IsADeviceErrorThatPointsToSetupAndNeverLogsTheKey() throws Exception {
        putAnswers(FakeBridge.json(401, "{\"errors\":[{\"description\":\"unauthorized user\"}],\"data\":[]}"));
        try (LogCapture log = LogCapture.ofRoot()) {
            Problem problem = problem(run(Fx.ROOM_1, new OnSpec(null), ON));
            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_ERROR);
            assertThat(problem.detail()).contains("app key");
            assertThat(log.everything()).anySatisfy(line -> assertThat(line).contains("SETUP.md"));
            assertThat(log.everything()).noneMatch(line -> line.contains("test-app-key-0000"));
        }
        assertThat(rig.kit.fake().requests().get(0).headers()).containsEntry("hue-application-key",
            "test-app-key-0000");
    }

    @Test
    void a403IsTreatedLikeA401() throws Exception {
        putAnswers(FakeBridge.json(403, ""));
        assertThat(problem(run(Fx.ROOM_1, new OnSpec(null), ON)).detail()).contains("app key");
    }

    @Test
    void anotherErrorStatusIsADeviceErrorAndADescriptionIsCleanedAndCut() throws Exception {
        String description = "x".repeat(300) + "\u0007";
        putAnswers(FakeBridge.json(500, "{\"errors\":[{\"description\":\"" + description + "\"}],\"data\":[]}"));
        Problem problem = problem(run(Fx.ROOM_1, new OnSpec(null), ON));
        assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_ERROR);
        assertThat(problem.detail()).doesNotContain("\u0007").hasSizeLessThan(300);
    }

    @Test
    void a429IsRetriedAfterTheBackoffAndThenSucceeds() throws Exception {
        putAnswers(FakeBridge.json(429, ""), FakeBridge.json(200, HueRig.OK));
        Future<Outcome> call = rig.async(() -> run(Fx.ROOM_1, new OnSpec(null), ON));
        rig.kit.awaitWaits(1);
        rig.kit.clock().advance(Duration.ofMillis(250));
        assertThat(call.get(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS))
            .isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(rig.kit.fake().requests()).hasSize(2);
    }

    @Test
    void a429ThatNeverEndsIsRateLimitedOnceTheFiveSecondBudgetIsSpent() throws Exception {
        rig.kit.fake().serveAlways(HueRig.groupedPath(20), FakeBridge.json(429, ""));
        Future<Outcome> call = rig.async(() -> run(Fx.ROOM_1, new OnSpec(null), ON));
        long wait = 250;
        for (int attempt = 1; attempt <= 4; attempt++) {
            awaitRequests(attempt);
            rig.kit.awaitWaits(attempt);
            rig.kit.clock().advance(Duration.ofMillis(wait));
            wait *= 2;
        }
        Problem problem = problem(call.get(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS));
        assertThat(problem.type()).isEqualTo(ProblemType.RATE_LIMITED);
        assertThat(rig.kit.fake().requests()).hasSize(5);
    }

    private void awaitRequests(int count) throws InterruptedException {
        rig.kit.fake().awaitRequestsTo(HueRig.groupedPath(20), count);
    }

    @Test
    void aResetBeforeTheAnswerIsRetriedOnceAndThenSucceeds() throws Exception {
        putAnswers(FakeBridge.closeWithoutAnswer(), FakeBridge.json(200, HueRig.OK));
        assertThat(run(Fx.ROOM_1, new OnSpec(null), ON)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(rig.kit.fake().requests()).hasSize(2);
        assertThat(rig.service.online()).isTrue();
    }

    @Test
    void aCallThatIsResetTwiceIsDeviceOfflineAndASecondSuchCallTakesTheBridgeOffline() throws Exception {
        putAnswers(FakeBridge.closeWithoutAnswer(), FakeBridge.closeWithoutAnswer(), FakeBridge.closeWithoutAnswer(),
            FakeBridge.closeWithoutAnswer());
        Problem problem = problem(run(Fx.ROOM_1, new OnSpec(null), ON));
        assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
        assertThat(problem.extensions()).containsEntry("reason", "reset");
        assertThat(rig.service.online()).as("one reset says little").isTrue();
        assertThat(problem(run(Fx.ROOM_1, new OnSpec(null), ON)).type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
        assertThat(rig.service.online()).as("a second reset in a row").isFalse();
    }

    @Test
    void aTimeoutKeepsTheBridgeOnlineAndTwoInARowTakeItOfflineAndTheNextCommandIs503() throws Exception {
        rig.close();
        rig = HueRig.running(Duration.ofMillis(400));
        CountDownLatch release = new CountDownLatch(1);
        try {
            rig.kit.fake().enqueue(FakeBridge.json(200, HueRig.OK));
            assertThat(run(Fx.ROOM_1, new OnSpec(null), ON)).isEqualTo(new Outcome.Succeeded(false, null));
            rig.kit.fake().enqueue(FakeBridge.holdUntil(release, FakeBridge.json(200, HueRig.OK)),
                FakeBridge.holdUntil(release, FakeBridge.json(200, HueRig.OK)));

            assertThat(problem(run(Fx.ROOM_1, new OnSpec(null), ON)).type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
            assertThat(rig.service.online()).as("one timeout says nothing about the bridge").isTrue();

            assertThat(problem(run(Fx.ROOM_1, new OnSpec(null), ON)).type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
            assertThat(rig.service.online()).as("two in a row").isFalse();

            assertThatThrownBy(() -> rig.enqueue(Fx.ROOM_1, new OnSpec(null)))
                .isInstanceOfSatisfying(CommandRejectedException.class,
                    e -> assertThat(e.problem().type()).isEqualTo(ProblemType.DEVICE_OFFLINE));
        } finally {
            release.countDown();
        }
    }

    @Test
    void aConnectionRefusedIsDeviceOffline() throws Exception {
        rig.kit.fake().close();
        Problem problem = problem(run(Fx.ROOM_1, new OnSpec(null), ON));
        assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
        assertThat(problem.extensions()).containsKey("reason");
    }

    @Test
    void beforeAnyCatalogueExistsACommandFailsAsUnknownWithNoCall() throws Exception {
        CatalogueService bare = new CatalogueService(Pins.NONE, new NoSink());
        HueExecutor executor = new HueExecutor(rig.client, rig.health, bare, () -> rig.queues, () -> { });
        Instant now = rig.kit.clock().instant();
        QueuedCommand command = new QueuedCommand(new OnSpec(null), new CommandId(UUID.randomUUID()), Fx.ROOM_1, now,
            "c");
        Outcome outcome = executor.execute(command, new ExecutionContext(null, ON, Fx.ROOM_1, rig.kit.clock(),
            now.plusSeconds(30)));
        assertThat(problem(outcome).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    /** A sink that ignores everything. */
    private static final class NoSink implements DeviceSink {
        @Override
        public void register(ResourceId resource) {
        }

        @Override
        public void report(ResourceId resource, Object reported) {
        }

        @Override
        public void occurrence(ResourceId resource, Object data) {
        }
    }

    @Test
    void theHomeIsNotAGroup() throws Exception {
        assertThat(problem(run(HueKinds.HOME, new OnSpec(null), ON)).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
    }
}
