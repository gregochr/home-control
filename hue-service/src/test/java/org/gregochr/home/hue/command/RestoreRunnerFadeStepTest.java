package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The end of a restore's fade is the command's enqueue tick plus the length it asked for, on the monotonic ticker.
 * Each test steps the wall clock by an hour, forwards or backwards, with a ticker coupled to the clock, and checks
 * the transition time the bridge was sent to the millisecond: a step of the wall clock changes nothing.
 */
class RestoreRunnerFadeStepTest extends RestoreTestBase {

    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration MILLI = Duration.ofMillis(1);
    private static final Duration LENGTH_OF_FADE = Duration.ofMillis(LENGTH);

    @BeforeEach
    @Override
    void start() throws Exception {
        rig = HueRig.steppable(TestPatience.SOCKET);
    }

    private ManualClock clock() {
        return rig.kit.clock();
    }

    private void step(Duration by) {
        clock().jumpTo(clock().instant().plus(by));
    }

    private void restoreAfterWaiting(Duration waited, Duration step) throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ZONE_A, AS_IS);
        long enqueuedTick = clock().ticker().getAsLong();
        Instant enqueuedAt = clock().instant();
        clock().advance(waited);
        step(step);

        DirectRuns.runEnqueuedAtTick(rig, Fx.ZONE_A, new RestoreSpec(LENGTH), enqueuedAt, enqueuedTick, null, null);
    }

    static Stream<Arguments> waitsAndTheirFades() {
        Stream.Builder<Arguments> cases = Stream.builder();
        for (Duration step : new Duration[] {HOUR, HOUR.negated()}) {
            cases.add(Arguments.of(step, Duration.ofMillis(4_000), 6_000));
            cases.add(Arguments.of(step, LENGTH_OF_FADE.minus(MILLI), 1));
            cases.add(Arguments.of(step, LENGTH_OF_FADE.minus(MILLI).plusNanos(1), 0));
            cases.add(Arguments.of(step, LENGTH_OF_FADE, 0));
            cases.add(Arguments.of(step, LENGTH_OF_FADE.plus(MILLI), 0));
            cases.add(Arguments.of(step, Duration.ofHours(2), 0));
        }
        return cases.build();
    }

    @ParameterizedTest
    @MethodSource("waitsAndTheirFades")
    void theTransitionIsWhatIsLeftOfTheFadeOnTheTickerAndNoStepOfTheWallClockChangesIt(Duration step,
            Duration waited, int expectedMs) throws Exception {
        restoreAfterWaiting(waited, step);

        assertThat(lightPuts()).hasSize(2)
            .allSatisfy(put -> assertThat(put.body()).endsWith(duration(expectedMs) + "}"));
    }

    @ParameterizedTest
    @ValueSource(longs = {3_600, -3_600})
    void aStepBetweenTheLightsDoesNotMoveTheEndOfTheFade(long stepSeconds) throws Exception {
        AtomicBoolean stepped = new AtomicBoolean();
        FakeBridge.Reply stepOnce = exchange -> {
            if (stepped.compareAndSet(false, true)) {
                step(Duration.ofSeconds(stepSeconds));
            }
            FakeBridge.json(200, HueRig.OK).send(exchange);
        };
        rig.kit.fake().serveAlways(HueRig.lightPath(100), stepOnce);
        rig.kit.fake().serveAlways(HueRig.lightPath(104), stepOnce);
        snapshotOf(Fx.ZONE_A, AS_IS);
        long enqueuedTick = clock().ticker().getAsLong();
        Instant enqueuedAt = clock().instant();
        clock().advance(Duration.ofMillis(2_500));

        DirectRuns.runEnqueuedAtTick(rig, Fx.ZONE_A, new RestoreSpec(LENGTH), enqueuedAt, enqueuedTick, null, null);

        assertThat(stepped).isTrue();
        assertThat(lightPuts()).hasSize(2)
            .allSatisfy(put -> assertThat(put.body()).endsWith(duration(7_500) + "}"));
    }
}
