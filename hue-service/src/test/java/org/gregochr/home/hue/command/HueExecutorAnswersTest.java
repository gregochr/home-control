package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.bridge.LogCapture;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.Pins;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Test;

/** What each answer of the bridge comes to: the outcome, and what the bridge component is told. */
class HueExecutorAnswersTest extends ExecutorTestBase {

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
        Future<Outcome> call = DirectRuns.async(() -> run(Fx.ROOM_1, new OnSpec(null), ON));
        rig.kit.awaitWaits(1);
        rig.kit.clock().advance(Duration.ofMillis(250));
        assertThat(call.get(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS))
            .isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(rig.kit.fake().requests()).hasSize(2);
    }

    @Test
    void a429ThatNeverEndsIsRateLimitedOnceTheFiveSecondBudgetIsSpent() throws Exception {
        rig.kit.fake().serveAlways(HueRig.groupedPath(20), FakeBridge.json(429, ""));
        Future<Outcome> call = DirectRuns.async(() -> run(Fx.ROOM_1, new OnSpec(null), ON));
        long wait = 250;
        for (int attempt = 1; attempt <= 4; attempt++) {
            rig.kit.fake().awaitRequestsTo(HueRig.groupedPath(20), attempt);
            rig.kit.awaitWaits(attempt);
            rig.kit.clock().advance(Duration.ofMillis(wait));
            wait *= 2;
        }
        Problem problem = problem(call.get(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS));
        assertThat(problem.type()).isEqualTo(ProblemType.RATE_LIMITED);
        assertThat(rig.kit.fake().requests()).hasSize(5);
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
        rig = HueRig.running(Duration.ofSeconds(2));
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
        CatalogueService bare = new CatalogueService(Pins.NONE, new NoReports());
        HueExecutor executor = new HueExecutor(rig.client, rig.health, bare, () -> rig.queues, () -> { });
        Instant now = rig.kit.clock().instant();
        QueuedCommand command = new QueuedCommand(new OnSpec(null), new CommandId(UUID.randomUUID()), Fx.ROOM_1, now,
            "c", 0L, rig.kit.clock().ticker().getAsLong());
        Outcome outcome = executor.execute(command, ExecutionContext.of(null, ON, Fx.ROOM_1, rig.kit.clock(),
            rig.kit.clock().ticker(), Duration.ofSeconds(30)));
        assertThat(problem(outcome).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    /** A sink that ignores everything. */
    private static final class NoReports implements DeviceReports {
        @Override
        public void register(ResourceId resource) {
        }

        @Override
        public void report(ResourceId resource, ReportsOnline reported) {
        }

        @Override
        public void occurrence(ResourceId resource, Object data) {
        }
    }
}
