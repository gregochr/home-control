package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.hue.bridge.BridgeResult.RateLimited;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * The 429 retry budget, the backoff and the limiter deadline that bounds a retry are all measured on the monotonic
 * ticker. Each test steps the wall clock by an hour, forwards or backwards, while the bridge is answering (a ticker
 * coupled to the manual clock moves with {@code advance} and not with {@code jumpTo}) and checks the budget's edges
 * to the nanosecond: a retry exactly at the end of the budget is still made, one nanosecond past it is not.
 */
class BridgeClientRetryBudgetStepTest {

    private static final String OK = "{\"errors\":[],\"data\":[]}";
    private static final Duration SECOND = Duration.ofSeconds(1);
    private static final Duration BACKOFF = Duration.ofMillis(250);
    private static final Duration HOUR = Duration.ofHours(1);

    private ClientRig rig;
    private LongSupplier ticker;

    @BeforeEach
    void start() throws Exception {
        rig = ClientRig.startSteppable();
        ticker = rig.clock.ticker();
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    static Stream<Duration> steps() {
        return Stream.of(HOUR, HOUR.negated());
    }

    private BridgeTimings timings(Duration retryBudget) {
        return new BridgeTimings(Duration.ofSeconds(2), Duration.ofSeconds(20), retryBudget, BACKOFF,
            Duration.ofSeconds(2), 4L * 1024 * 1024);
    }

    /** An answer that steps the wall clock before it replies, as an NTP step in the middle of a call would. */
    private FakeBridge.Reply stepThen(Duration step, FakeBridge.Reply reply) {
        return exchange -> {
            rig.clock.jumpTo(rig.clock.instant().plus(step));
            reply.send(exchange);
        };
    }

    private static BridgeResult<JsonNode> result(Future<BridgeResult<JsonNode>> call) throws Exception {
        return call.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @MethodSource("steps")
    void aRetryExactlyAtTheEndOfTheBudgetIsMadeWhateverTheWallClockDidDuringTheCall(Duration step)
            throws Exception {
        BridgeClient client = rig.client(timings(BACKOFF));
        rig.fake.enqueue(stepThen(step, FakeBridge.json(429, "")), FakeBridge.json(200, OK));
        long start = ticker.getAsLong();

        Future<BridgeResult<JsonNode>> call = rig.async(() -> client.getAll(rig.farDeadline()));
        rig.waiter.awaitEntries(1);
        assertThat(rig.waiter.deadlines().get(0).tick() - start).as("the backoff is 250 ms of ticker")
            .isEqualTo(BACKOFF.toNanos());
        rig.clock.advance(BACKOFF);

        assertThat(result(call)).isInstanceOf(Ok.class);
        assertThat(rig.fake.requests()).hasSize(2);
    }

    @ParameterizedTest
    @MethodSource("steps")
    void aRetryOneNanosecondPastTheBudgetIsNotMadeWhateverTheWallClockDidDuringTheCall(Duration step)
            throws Exception {
        BridgeClient client = rig.client(timings(BACKOFF.minusNanos(1)));
        rig.fake.enqueue(stepThen(step, FakeBridge.json(429, "")), FakeBridge.json(200, OK));

        assertThat(client.getAll(rig.farDeadline())).isEqualTo(new RateLimited<>());

        assertThat(rig.fake.requests()).hasSize(1);
        assertThat(rig.waiter.entries()).isZero();
    }

    @ParameterizedTest
    @MethodSource("steps")
    void aTurnAtTheLimiterExactlyAtTheEndOfTheBudgetIsUsed(Duration step) throws Exception {
        BridgeLimiter limiter = rig.limiter(Duration.ofSeconds(2),
            Duration.ofSeconds(2));
        BridgeClient client = rig.client(timings(Duration.ofSeconds(2)), limiter);
        rig.fake.enqueue(stepThen(step, FakeBridge.json(429, "")), FakeBridge.json(200, OK));
        long start = ticker.getAsLong();

        Future<BridgeResult<JsonNode>> call = rig.async(() -> client.getAll(rig.farDeadline()));
        rig.waiter.awaitEntries(1);
        rig.clock.advance(BACKOFF);
        rig.waiter.awaitEntries(2);
        Deadline wait = rig.waiter.deadlines().get(1);
        assertThat(wait.tick() - start).as("the limiter wait ends at the turn, which is the budget's end")
            .isEqualTo(Duration.ofSeconds(2).toNanos());
        rig.clock.advance(Duration.ofMillis(1_750));

        assertThat(result(call)).isInstanceOf(Ok.class);
        assertThat(rig.fake.requests()).hasSize(2);
    }

    @ParameterizedTest
    @MethodSource("steps")
    void aTurnAtTheLimiterOneNanosecondPastTheEndOfTheBudgetIsNotUsed(Duration step) throws Exception {
        BridgeLimiter limiter = rig.limiter(Duration.ofSeconds(2).plusNanos(1), Duration.ofSeconds(2));
        BridgeClient client = rig.client(timings(Duration.ofSeconds(2)), limiter);
        rig.fake.enqueue(stepThen(step, FakeBridge.json(429, "")), FakeBridge.json(200, OK));
        long start = ticker.getAsLong();

        Future<BridgeResult<JsonNode>> call = rig.async(() -> client.getAll(rig.farDeadline()));
        rig.waiter.awaitEntries(1);
        rig.clock.advance(BACKOFF);
        rig.waiter.awaitEntries(2);
        assertThat(rig.waiter.deadlines().get(1).tick() - start).as("the wait is bounded by the budget plus 1 ns")
            .isEqualTo(Duration.ofSeconds(2).toNanos() + 1);
        rig.clock.advance(Duration.ofMillis(1_750).plusNanos(1));

        assertThat(result(call)).isEqualTo(new RateLimited<>());
        assertThat(rig.fake.requests()).hasSize(1);
    }

    @ParameterizedTest
    @MethodSource("steps")
    void theBudgetCountsFromTheFirstAttemptOnTheTickerAfterAStepWhileTheCallWaited(Duration step) throws Exception {
        BridgeClient client = rig.client(timings(SECOND));
        rig.fake.enqueue(FakeBridge.json(429, ""), FakeBridge.json(429, ""), FakeBridge.json(429, ""),
            FakeBridge.json(200, OK));
        long start = ticker.getAsLong();

        Future<BridgeResult<JsonNode>> call = rig.async(() -> client.getAll(rig.farDeadline()));
        rig.waiter.awaitEntries(1);
        rig.clock.jumpTo(rig.clock.instant().plus(step));
        rig.clock.advance(BACKOFF);
        rig.waiter.awaitEntries(2);
        assertThat(rig.waiter.deadlines().get(1).tick() - start).as("the second backoff, 500 ms after the first")
            .isEqualTo(Duration.ofMillis(750).toNanos());
        rig.clock.jumpTo(rig.clock.instant().plus(step));
        rig.clock.advance(Duration.ofMillis(500));

        assertThat(result(call)).as("the next backoff would end past the 1 s budget").isEqualTo(new RateLimited<>());
        assertThat(rig.fake.requests()).hasSize(3);
    }

    @Test
    void aLimiterOnAnotherTickerIsRefusedWhenTheClientIsBuilt() {
        BridgeLimiter elsewhere = new BridgeLimiter(new ManualTicker(), rig.waiter, BACKOFF, BACKOFF);

        assertThatIllegalArgumentException().isThrownBy(() -> rig.client(timings(BACKOFF), elsewhere))
            .withMessage("The limiter is not on the client's ticker");
    }

    @Test
    void aDeadlineOnAnotherTickerIsRefusedBeforeAnythingIsSent() {
        BridgeClient client = rig.client(timings(BACKOFF));
        Deadline elsewhere = Deadline.after(new ManualTicker(), HOUR);

        assertThatIllegalArgumentException().isThrownBy(() -> client.getAll(elsewhere))
            .withMessageContaining("bridge client");
        assertThat(rig.fake.requests()).isEmpty();
    }
}
