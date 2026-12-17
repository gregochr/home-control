package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.bridge.BridgeResult;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import tools.jackson.databind.JsonNode;

/** What the bridge's answer to a command becomes: the outcome, the problem and its detail, for every kind of answer. */
class BridgeOutcomesTest {

    private HueRig rig;
    private AtomicInteger refreshes;
    private BridgeOutcomes outcomes;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.planning();
        refreshes = new AtomicInteger();
        outcomes = new BridgeOutcomes(rig.health, refreshes::incrementAndGet);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private Problem failure(BridgeResult<JsonNode> result) {
        Outcome.Executed outcome = outcomes.settle(result, outcomes.mark());
        assertThat(outcome).isInstanceOf(Outcome.Failed.class);
        return ((Outcome.Failed) outcome).problem();
    }

    @Test
    void aCommandsBooting503SettledInTheGenerationItBeganInTakesTheBridgeOffline() {
        outcomes.settle(new BridgeResult.Unreachable<>(BridgeResult.Reason.BOOTING), outcomes.mark());

        assertThat(rig.service.online()).isFalse();
    }

    @Test
    void aCommandsBooting503ThatSettlesAfterTheStreamHasCaughtUpAgainLeavesTheBridgeOnline() {
        long since = outcomes.mark();
        BridgeKit.caughtUp(rig.health);

        Outcome.Executed outcome =
            outcomes.settle(new BridgeResult.Unreachable<>(BridgeResult.Reason.BOOTING), since);

        assertThat(outcome).as("the command itself still failed offline").isInstanceOf(Outcome.Failed.class);
        assertThat(rig.service.online()).as("the recovered bridge stays online").isTrue();
    }

    @Test
    void anOkAnswerSucceedsWithNothingAppliedAndRefreshesNothing() {
        assertThat(outcomes.settle(new BridgeResult.Ok<>(null), outcomes.mark()))
            .isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(refreshes).hasValue(0);
    }

    @Test
    void aMissingResourceIs404AndAsksForAFreshReadOfTheBridge() {
        Problem problem = failure(new BridgeResult.BridgeErrors<>(404, List.of()));
        assertThat(problem.type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(problem.detail()).isEqualTo("The bridge no longer has this resource");
        assertThat(refreshes).hasValue(1);
    }

    @Test
    void aRejectedRequestIsInvalidAndQuotesWhatTheBridgeSaid() {
        Problem described = failure(new BridgeResult.BridgeErrors<>(400, List.of("bad one", "bad two")));
        assertThat(described.type()).isEqualTo(ProblemType.INVALID_REQUEST);
        assertThat(described.detail()).isEqualTo("The bridge rejected the request: bad one; bad two");
        Problem bare = failure(new BridgeResult.BridgeErrors<>(400, List.of()));
        assertThat(bare.type()).isEqualTo(ProblemType.INVALID_REQUEST);
        assertThat(bare.detail()).isEqualTo("The bridge rejected the request");
        assertThat(refreshes).hasValue(0);
    }

    @Test
    void aLongDescriptionIsCutToTheLimit() {
        String long250 = "x".repeat(250);
        String detail = failure(new BridgeResult.BridgeErrors<>(400, List.of(long250))).detail();
        assertThat(detail).startsWith("The bridge rejected the request: x");
        assertThat(detail.length()).isLessThan("The bridge rejected the request: ".length() + 250);
        assertThat(BridgeOutcomes.DESCRIPTION_LENGTH).isEqualTo(200);
    }

    @Test
    void aRevokedKeyIsADeviceErrorThatNamesTheKeyAndNotTheBridgesWords() {
        for (int status : new int[] {401, 403}) {
            Problem problem = failure(new BridgeResult.BridgeErrors<>(status, List.of("secret words")));
            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_ERROR);
            assertThat(problem.detail()).isEqualTo("The bridge refused the service's app key");
        }
    }

    @Test
    void anyOtherErrorIsADeviceErrorWithTheDescriptionIfThereIsOne() {
        Problem described = failure(new BridgeResult.BridgeErrors<>(500, List.of("boom")));
        assertThat(described.type()).isEqualTo(ProblemType.DEVICE_ERROR);
        assertThat(described.detail()).isEqualTo("The bridge answered with an error: boom");
        Problem bare = failure(new BridgeResult.BridgeErrors<>(500, List.of()));
        assertThat(bare.detail()).isEqualTo("The bridge answered with an error");
        assertThat(failure(new BridgeResult.BridgeErrors<>(402, List.of())).type()).isEqualTo(ProblemType.DEVICE_ERROR);
        assertThat(failure(new BridgeResult.BridgeErrors<>(405, List.of())).type()).isEqualTo(ProblemType.DEVICE_ERROR);
    }

    @Test
    void rateLimitingIsItsOwnProblem() {
        Problem problem = failure(new BridgeResult.RateLimited<>());
        assertThat(problem.type()).isEqualTo(ProblemType.RATE_LIMITED);
        assertThat(problem.detail()).isEqualTo("The bridge kept answering that it is rate limited");
        assertThat(problem.extensions()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(BridgeResult.Reason.class)
    void anUnreachableBridgeIsOfflineWithTheReasonInKebabCase(BridgeResult.Reason reason) {
        Problem problem = failure(new BridgeResult.Unreachable<>(reason));
        assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
        assertThat(problem.detail()).isEqualTo("The bridge could not be reached");
        assertThat(problem.extensions()).isEqualTo(Map.of("reason", reason.name().toLowerCase(java.util.Locale.ROOT)
            .replace('_', '-')));
    }

    @Test
    void aTimeoutAtTheLimiterNamesThatStepAndAnyOtherTimeoutDoesNot() {
        Problem limiter = failure(new BridgeResult.TimedOut<>(BridgeResult.Stage.LIMITER, true));
        assertThat(limiter.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
        assertThat(limiter.detail()).isEqualTo("The bridge did not answer in time");
        assertThat(limiter.extensions()).isEqualTo(Map.of("failedStep", "limiter"));
        Problem request = failure(new BridgeResult.TimedOut<>(BridgeResult.Stage.REQUEST, false));
        assertThat(request.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
        assertThat(request.extensions()).isEmpty();
    }

    @Test
    void aDeclinedCallIsASkippedSuccessThatTouchesNeitherTheHealthNorTheCache() {
        Outcome.Executed outcome = outcomes.settle(new BridgeResult.Declined<>(), outcomes.mark());

        assertThat(outcome).isEqualTo(new Outcome.Succeeded(true, null));
        assertThat(refreshes).hasValue(0);
    }
}
