package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Every elapsed time and deadline in the queues runs on the monotonic ticker. Each test steps the wall clock forwards
 * or backwards by an hour while the ticker moves normally, and the answer must follow the ticker only.
 */
class MonotonicTimeTest {

    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration LIMIT = Duration.ofSeconds(60);
    private static final String HEAD = "queue hue:rooms/lounge head";
    private static final String RUNNING = "queue hue:rooms/lounge running";

    private final ManualTicker ticker = new ManualTicker();
    private final QueueHarness h = new QueueHarness("lounge");

    @BeforeEach
    void tickSeparately() {
        h.clock.tickWith(ticker);
    }

    private static FakeCommandSpec staleAfterFiveSeconds() {
        return FakeCommandSpec.named("stale").staleAfter(Duration.ofSeconds(5)).build();
    }

    private void wallClockForward() {
        h.clock.jumpTo(h.clock.instant().plus(HOUR));
    }

    private void wallClockBack() {
        h.clock.jumpTo(h.clock.instant().minus(HOUR));
    }

    private boolean healthy(String check) {
        return h.liveness.evaluate().checks().get(check).healthy();
    }

    @Test
    void aWallClockStepForwardsDoesNotMakeAWaitingCommandStale() {
        CommandId id = h.enqueue("lounge", staleAfterFiveSeconds());

        wallClockForward();
        ticker.advance(Duration.ofSeconds(4));
        h.runNext("lounge");

        assertThat(h.outcome(id)).isInstanceOf(Outcome.Succeeded.class);
        assertThat(h.seen).hasSize(1);
    }

    @Test
    void aWallClockStepBackwardsDoesNotKeepAStaleCommandAlive() {
        CommandId id = h.enqueue("lounge", staleAfterFiveSeconds());

        wallClockBack();
        ticker.advance(Duration.ofSeconds(6));
        h.runNext("lounge");

        assertThat(h.outcome(id)).isEqualTo(Outcomes.droppedStale());
        assertThat(h.seen).isEmpty();
    }

    @Test
    void exactlyTheLimitOnTheTickerIsStillFreshAndOneNanosecondMoreIsStale() {
        CommandId fresh = h.enqueue("lounge", staleAfterFiveSeconds());
        ticker.advance(Duration.ofSeconds(5));
        h.runNext("lounge");
        CommandId late = h.enqueue("lounge", staleAfterFiveSeconds());
        ticker.advance(Duration.ofSeconds(5).plusNanos(1));
        h.runNext("lounge");

        assertThat(h.outcome(fresh)).isInstanceOf(Outcome.Succeeded.class);
        assertThat(h.outcome(late)).isEqualTo(Outcomes.droppedStale());
    }

    @Test
    void aMergedCommandKeepsTheEarlierTickSoItGoesStaleOnTheEarlierClock() {
        FakeCommandSpec first = FakeCommandSpec.named("first").family("lighting").staleAfter(Duration.ofSeconds(5))
            .build();
        FakeCommandSpec second = FakeCommandSpec.named("second").family("lighting")
            .staleAfter(Duration.ofSeconds(5)).combine(earlier -> Optional.of(
                new Combination.Merged(FakeCommandSpec.named("merged").family("lighting")
                    .staleAfter(Duration.ofSeconds(5)).build()))).build();
        h.enqueue("lounge", first);
        ticker.advance(Duration.ofSeconds(4));
        CommandId survivor = h.enqueue("lounge", second);
        ticker.advance(Duration.ofSeconds(2));

        h.runNext("lounge");

        assertThat(h.outcome(survivor)).isEqualTo(Outcomes.droppedStale());
    }

    @Test
    void theRunningCheckFailsAtSixtySecondsOnTheTickerWhateverTheWallClockDoes() {
        boolean[] checks = new boolean[4];
        h.behaviour = (command, context) -> {
            wallClockForward();
            ticker.advance(LIMIT.minusSeconds(1));
            checks[0] = healthy(RUNNING);
            wallClockBack();
            ticker.advance(Duration.ofSeconds(1));
            checks[1] = healthy(RUNNING);
            h.clock.jumpTo(h.clock.instant().plus(HOUR.multipliedBy(5)));
            checks[2] = healthy(RUNNING);
            return new Outcome.Succeeded(false, null);
        };
        h.enqueue("lounge", TestSpecs.on());

        h.runNext("lounge");

        assertThat(checks).containsExactly(true, false, false, false);
        assertThat(healthy(RUNNING)).isTrue();
    }

    @Test
    void aWallClockStepBackwardsCannotHideAWedgedRunningCommand() {
        AtomicReference<String> reason = new AtomicReference<>();
        h.behaviour = (command, context) -> {
            wallClockBack();
            ticker.advance(Duration.ofMinutes(2));
            reason.set(h.liveness.evaluate().checks().get(RUNNING).reason());
            return new Outcome.Succeeded(false, null);
        };
        h.enqueue("lounge", TestSpecs.on());

        h.runNext("lounge");

        assertThat(reason.get()).isEqualTo("a command has been running for 120 s");
    }

    @Test
    void theHeadCheckFailsAtSixtySecondsOnTheTickerWhateverTheWallClockDoes() {
        h.enqueue("lounge", TestSpecs.on());

        wallClockForward();
        ticker.advance(LIMIT.minusNanos(1));
        assertThat(healthy(HEAD)).isTrue();
        wallClockBack();
        ticker.advance(Duration.ofNanos(1));
        assertThat(healthy(HEAD)).isFalse();
        assertThat(h.liveness.evaluate().checks().get(HEAD).reason()).isEqualTo("the head command has waited for 60 s");
    }

    @Test
    void aWallClockStepAloneNeverFailsAHealthyQueue() {
        h.enqueue("lounge", TestSpecs.on());

        wallClockForward();
        assertThat(h.liveness.evaluate().healthy()).isTrue();
        wallClockBack();
        wallClockBack();
        assertThat(h.liveness.evaluate().healthy()).isTrue();
    }

    @Test
    void anOutcomeIsKeptForTenMinutesOnTheTickerNotTheWallClock() {
        CommandId id = h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");

        wallClockForward();
        ticker.advance(OutcomeStore.TTL.minusNanos(1));
        assertThat(h.queues.status(id)).isPresent();
        wallClockBack();
        ticker.advance(Duration.ofNanos(1));

        assertThat(h.queues.status(id)).isEmpty();
    }

    @Test
    void aWallClockStepForwardsAloneDoesNotExpireAnOutcome() {
        CommandId id = h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");

        h.clock.jumpTo(h.clock.instant().plus(Duration.ofDays(2)));

        assertThat(h.queues.status(id)).isPresent();
        assertThat(h.queues.outcomes().recent(null, null, 10)).hasSize(1);
    }

    @Test
    void theExecutionDeadlineRunsOnTheTickerAndTheWallDeadlineStaysATimestamp() {
        AtomicReference<ExecutionContext> seen = new AtomicReference<>();
        AtomicReference<Duration> atStart = new AtomicReference<>();
        AtomicReference<Duration> later = new AtomicReference<>();
        Instant[] started = new Instant[1];
        h.behaviour = (command, context) -> {
            seen.set(context);
            started[0] = h.clock.instant();
            atStart.set(context.remaining());
            wallClockForward();
            ticker.advance(Duration.ofSeconds(12));
            later.set(context.remaining());
            return new Outcome.Succeeded(false, null);
        };
        h.enqueue("lounge", TestSpecs.on());

        h.runNext("lounge");

        assertThat(atStart.get()).isEqualTo(Duration.ofSeconds(30));
        assertThat(later.get()).isEqualTo(Duration.ofSeconds(18));
        assertThat(seen.get().deadline()).isEqualTo(started[0].plusSeconds(30));
    }
}
