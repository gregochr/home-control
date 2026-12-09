package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A command's run-time deadline and the limiter's spacing are both measured on the monotonic ticker, so a step of the
 * wall clock while a command waits for its turn at the limiter neither fails it with a limiter timeout nor holds it
 * back. The bridge's real limiter runs on manual time with a ticker coupled to the clock, and each test steps the
 * wall clock by an hour, forwards or backwards, while the command is parked at the limiter.
 */
class HueExecutorDeadlineStepTest extends ExecutorTestBase {

    private static final Duration GROUP_SPACING = Duration.ofSeconds(1);

    private long grantedTick;

    @BeforeEach
    @Override
    void start() throws Exception {
        rig = HueRig.steppableLimited();
    }

    private ManualClock clock() {
        return rig.kit.clock();
    }

    /** Sends a first group call, so that the next one has to wait a second for its turn. */
    private void useTheLimiter() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK), FakeBridge.json(200, HueRig.OK));
        assertThat(run(Fx.ROOM_1, new OnSpec(null), ON)).isEqualTo(new Outcome.Succeeded(false, null));
        grantedTick = clock().ticker().getAsLong();
    }

    private Future<Outcome> runWithDeadlineAt(long deadlineTick) {
        ManualClock clock = clock();
        QueuedCommand command = new QueuedCommand(new OnSpec(null), new CommandId(UUID.randomUUID()), Fx.ROOM_1,
            clock.instant(), HueRig.CLIENT, 0L, clock.ticker().getAsLong());
        ExecutionContext context = new ExecutionContext(null, ON, Fx.ROOM_1, clock,
            clock.instant().plus(Duration.ofNanos(deadlineTick - clock.ticker().getAsLong())), clock.ticker(),
            deadlineTick);
        return DirectRuns.async(() -> rig.executor.execute(command, context));
    }

    private Outcome waitFor(Future<Outcome> call) throws Exception {
        return call.get(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @ValueSource(longs = {3_600, -3_600})
    void aStepOfTheWallClockWhileACommandWaitsAtTheLimiterNeitherFailsNorHoldsItBack(long stepSeconds)
            throws Exception {
        useTheLimiter();
        Future<Outcome> call = DirectRuns.async(() -> run(Fx.ROOM_1, new OnSpec(null), ON));
        rig.kit.awaitWaits(1);

        clock().jumpTo(clock().instant().plusSeconds(stepSeconds));
        clock().advance(GROUP_SPACING);

        assertThat(waitFor(call)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(rig.kit.fake().requests()).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(longs = {3_600, -3_600})
    void aDeadlineExactlyWhenTheTurnComesIsALimiterTimeoutWhateverTheWallClockDid(long stepSeconds)
            throws Exception {
        useTheLimiter();
        Future<Outcome> call = runWithDeadlineAt(grantedTick + GROUP_SPACING.toNanos());
        rig.kit.awaitWaits(1);

        clock().jumpTo(clock().instant().plusSeconds(stepSeconds));
        clock().advance(GROUP_SPACING);

        Problem problem = problem(waitFor(call));
        assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
        assertThat(problem.extensions()).containsEntry("failedStep", "limiter");
        assertThat(rig.kit.fake().requests()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(longs = {3_600, -3_600})
    void aDeadlineOneNanosecondAfterTheTurnComesIsNotALimiterTimeout(long stepSeconds) throws Exception {
        useTheLimiter();
        Future<Outcome> call = runWithDeadlineAt(grantedTick + GROUP_SPACING.toNanos() + 1);
        rig.kit.awaitWaits(1);

        clock().jumpTo(clock().instant().plusSeconds(stepSeconds));
        clock().advance(GROUP_SPACING);

        // The turn came with one nanosecond to spare, so the call was sent; that is too little time for the bridge to
        // answer, which is a timeout of the request and not of the limiter.
        Problem problem = problem(waitFor(call));
        assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
        assertThat(problem.extensions()).doesNotContainKey("failedStep");
    }
}
