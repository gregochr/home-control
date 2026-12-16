package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.hue.bridge.BridgeResult.RateLimited;
import org.gregochr.home.hue.bridge.BridgeResult.Stage;
import org.gregochr.home.hue.bridge.BridgeResult.TimedOut;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The 429 backoff: it waits through the waiter on manual time, re-takes the limiter, and stops at its budget. */
class BridgeClientRetryTest {

    private static final String OK = "{\"errors\":[],\"data\":[]}";
    private static final Duration SECOND = Duration.ofSeconds(1);

    private ClientRig rig;

    @BeforeEach
    void start() throws Exception {
        rig = ClientRig.start();
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private BridgeTimings timings(Duration retryBudget) {
        return new BridgeTimings(Duration.ofSeconds(2), TestPatience.SOCKET, retryBudget, Duration.ofMillis(250),
            Duration.ofSeconds(2), 4L * 1024 * 1024);
    }

    private static BridgeResult<JsonNode> result(Future<BridgeResult<JsonNode>> call) throws Exception {
        return call.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * Makes one call first, so that the call under test finds the TLS connection already open: its short deadline
     * is real time, and must not be spent on the handshake of a loaded machine. The scripted replies follow it.
     */
    private void warm(BridgeClient client, FakeBridge.Reply... then) throws Exception {
        rig.fake.enqueue(FakeBridge.json(200, OK));
        assertThat(client.getAll(rig.farDeadline())).isInstanceOf(Ok.class);
        rig.fake.enqueue(then);
    }

    @Test
    void a429IsRetriedAfterTheBackoffAndTheLimiterIsTakenAgain() throws Exception {
        BridgeLimiter limiter = rig.limiter(SECOND, Duration.ofMillis(100));
        BridgeClient client = rig.client(timings(Duration.ofSeconds(5)), limiter);
        rig.fake.enqueue(FakeBridge.json(429, ""), FakeBridge.json(200, OK));
        Instant start = rig.clock.instant();

        Future<BridgeResult<JsonNode>> call = rig.async(() -> client.getAll(rig.farDeadline()));
        rig.waiter.awaitEntries(1);
        assertThat(rig.waiter.untils()).containsExactly(start.plusMillis(250));
        assertThat(rig.fake.requests()).hasSize(1);

        rig.clock.advance(Duration.ofMillis(250));
        rig.waiter.awaitEntries(2);
        assertThat(rig.waiter.untils().get(1)).as("the limiter still holds the second call back")
            .isEqualTo(start.plus(SECOND));
        assertThat(rig.fake.requests()).hasSize(1);

        rig.clock.advance(Duration.ofMillis(750));

        assertThat(result(call)).isInstanceOf(Ok.class);
        assertThat(rig.fake.requests()).hasSize(2);
    }

    @Test
    void aBodySupplierIsAskedAgainOnTheRetryAndMayDeclineItThen() throws Exception {
        BridgeLimiter limiter = rig.limiter(SECOND, Duration.ofMillis(100));
        BridgeClient client = rig.client(timings(Duration.ofSeconds(5)), limiter);
        rig.fake.enqueue(FakeBridge.json(429, ""));
        java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();

        Future<BridgeResult<JsonNode>> call = rig.async(() -> client.putGroupedLight("g1",
            () -> asked.incrementAndGet() == 1 ? BridgeJson.mapper().readTree("{}") : null, rig.farDeadline()));
        rig.waiter.awaitEntries(1);
        rig.clock.advance(Duration.ofMillis(250));
        rig.waiter.awaitEntries(2);
        rig.clock.advance(SECOND);

        assertThat(result(call)).isInstanceOf(BridgeResult.Declined.class);
        assertThat(asked).hasValue(2);
        assertThat(rig.fake.requests()).as("only the first attempt was sent").hasSize(1);
    }

    @Test
    void theBackoffDoublesAndStopsRetryingWhenTheNextWaitWouldPassTheBudget() throws Exception {
        BridgeClient client = rig.client(timings(SECOND));
        for (int answers = 0; answers < 4; answers++) {
            rig.fake.enqueue(FakeBridge.json(429, ""));
        }
        Instant start = rig.clock.instant();

        Future<BridgeResult<JsonNode>> call = rig.async(() -> client.getAll(rig.farDeadline()));
        rig.waiter.awaitEntries(1);
        assertThat(rig.waiter.untils()).containsExactly(start.plusMillis(250));
        rig.clock.advance(Duration.ofMillis(250));
        rig.waiter.awaitEntries(2);
        assertThat(rig.waiter.untils().get(1)).isEqualTo(start.plusMillis(750));
        rig.clock.advance(Duration.ofMillis(500));

        assertThat(result(call)).isEqualTo(new RateLimited<>());
        assertThat(rig.fake.requests()).hasSize(3);
        assertThat(rig.waiter.entries()).isEqualTo(2);
    }

    @Test
    void aRetryExactlyAtTheEndOfTheBudgetIsStillMade() throws Exception {
        BridgeClient client = rig.client(timings(Duration.ofMillis(250)));
        rig.fake.enqueue(FakeBridge.json(429, ""), FakeBridge.json(200, OK));

        Future<BridgeResult<JsonNode>> call = rig.async(() -> client.getAll(rig.farDeadline()));
        rig.waiter.awaitEntries(1);
        rig.clock.advance(Duration.ofMillis(250));

        assertThat(result(call)).isInstanceOf(Ok.class);
    }

    @Test
    void aRetryOneNanosecondPastTheBudgetIsNotMade() throws Exception {
        BridgeClient client = rig.client(timings(Duration.ofMillis(249)));
        rig.fake.enqueue(FakeBridge.json(429, ""));

        assertThat(client.getAll(rig.farDeadline())).isEqualTo(new RateLimited<>());
        assertThat(rig.fake.requests()).hasSize(1);
        assertThat(rig.waiter.entries()).isZero();
    }

    @Test
    void theBudgetCountsFromTheFirstAttemptNotFromTheCall() throws Exception {
        BridgeLimiter limiter = rig.limiter(SECOND, SECOND);
        BridgeClient client = rig.client(timings(Duration.ofMillis(1300)), limiter);
        rig.fake.enqueue(FakeBridge.json(200, OK), FakeBridge.json(429, ""), FakeBridge.json(200, OK));
        assertThat(client.getAll(rig.farDeadline())).isInstanceOf(Ok.class);
        Instant firstCallAt = rig.clock.instant();

        Future<BridgeResult<JsonNode>> second = rig.async(() -> client.getAll(rig.farDeadline()));
        rig.waiter.awaitEntries(1);
        assertThat(rig.waiter.untils().get(0)).isEqualTo(firstCallAt.plus(SECOND));
        rig.clock.advance(SECOND);
        rig.waiter.awaitEntries(2);
        rig.clock.advance(Duration.ofMillis(250));
        rig.waiter.awaitEntries(3);
        rig.clock.advance(Duration.ofMillis(750));

        assertThat(result(second)).isInstanceOf(Ok.class);
    }

    @Test
    void aRetryHeldAtTheLimiterPastTheBudgetIsRateLimitedAndSendsNothingMore() throws Exception {
        BridgeLimiter limiter = rig.limiter(Duration.ofSeconds(3), Duration.ofSeconds(3));
        BridgeClient client = rig.client(timings(Duration.ofSeconds(2)), limiter);
        rig.fake.enqueue(FakeBridge.json(429, ""), FakeBridge.json(200, OK));
        Instant start = rig.clock.instant();

        Future<BridgeResult<JsonNode>> call = rig.async(() -> client.getAll(rig.farDeadline()));
        rig.waiter.awaitEntries(1);
        rig.clock.advance(Duration.ofMillis(250));
        rig.waiter.awaitEntries(2);
        assertThat(rig.waiter.untils().get(1)).as("the limiter wait ends with the budget, not at the spacing")
            .isEqualTo(start.plusSeconds(2).plusNanos(1));
        rig.clock.advance(Duration.ofMillis(1750).plusNanos(1));

        assertThat(result(call)).isEqualTo(new RateLimited<>());
        assertThat(rig.fake.requests()).hasSize(1);
    }

    @Test
    void aCommandDeadlineThatComesBeforeTheBudgetIsStillADeviceTimeoutAtTheLimiter() throws Exception {
        BridgeLimiter limiter = rig.limiter(Duration.ofSeconds(3), Duration.ofSeconds(3));
        BridgeClient client = rig.client(timings(Duration.ofSeconds(5)), limiter);
        rig.fake.enqueue(FakeBridge.json(429, ""), FakeBridge.json(200, OK));
        Deadline deadline = rig.deadlineIn(Duration.ofMillis(1500));

        Future<BridgeResult<JsonNode>> call = rig.async(() -> client.getAll(deadline));
        rig.waiter.awaitEntries(1);
        rig.clock.advance(Duration.ofMillis(250));
        rig.waiter.awaitEntries(2);
        rig.clock.advance(Duration.ofMillis(1250));

        assertThat(result(call)).isEqualTo(new TimedOut<>(Stage.LIMITER, false));
        assertThat(rig.fake.requests()).hasSize(1);
    }

    @Test
    void aTurnGrantedJustAsTheBudgetRunsOutIsNotUsed() throws Exception {
        new ArmedTicker(rig.clock, SECOND, SECOND);
        Waiter quiet = ArmedTicker.quietly(rig.waiter);
        BridgeLimiter limiter = new BridgeLimiter(rig.clock.ticker(), quiet, SECOND, SECOND);
        BridgeClient client = rig.clientWaiting(quiet, timings(Duration.ofMillis(1500)), limiter);
        rig.fake.enqueue(FakeBridge.json(429, ""), FakeBridge.json(200, OK));

        Future<BridgeResult<JsonNode>> call = rig.async(() -> client.getAll(rig.farDeadline()));
        rig.waiter.awaitEntries(1);
        rig.clock.advance(Duration.ofMillis(250));
        rig.waiter.awaitEntries(2);
        rig.clock.advance(Duration.ofMillis(750));

        assertThat(result(call)).isEqualTo(new RateLimited<>());
        assertThat(rig.fake.requests()).hasSize(1);
    }

    @Test
    void eachCallGetsItsOwnFullRetryBudgetAfterAnEarlierCallSpentMostOfItsOwn() throws Exception {
        BridgeClient client = rig.client(timings(Duration.ofSeconds(5)), rig.freeLimiter());
        rig.fake.enqueue(FakeBridge.json(429, ""), FakeBridge.json(200, OK));
        Future<BridgeResult<JsonNode>> first = rig.async(() -> client.getAll(rig.farDeadline()));
        rig.waiter.awaitEntries(1);
        rig.clock.advance(Duration.ofSeconds(4));
        assertThat(result(first)).as("the first call used about 4 s of its 5 s").isInstanceOf(Ok.class);

        rig.fake.enqueue(FakeBridge.json(429, ""), FakeBridge.json(200, OK));
        Future<BridgeResult<JsonNode>> second = rig.async(() -> client.getAll(rig.farDeadline()));
        rig.waiter.awaitEntries(2);
        rig.clock.advance(Duration.ofSeconds(4));

        assertThat(result(second)).as("8 s in all, but 4 s of the second call's own budget")
            .isInstanceOf(Ok.class);
        assertThat(rig.fake.requests()).hasSize(4);
    }

    @Test
    void aCommandDeadlineBeforeTheNextRetryEndsItAtOnce() throws Exception {
        BridgeClient client = rig.client(timings(Duration.ofSeconds(5)));
        warm(client, FakeBridge.json(429, ""));

        BridgeResult<JsonNode> result = client.getAll(rig.deadlineIn(Duration.ofMillis(200)));

        assertThat(result).isEqualTo(new RateLimited<>());
        assertThat(rig.fake.requests()).hasSize(2);
        assertThat(rig.waiter.entries()).isZero();
    }

    @Test
    void aCommandDeadlineExactlyAtTheNextRetryEndsItAtOnce() throws Exception {
        BridgeClient client = rig.client(timings(Duration.ofSeconds(5)));
        warm(client, FakeBridge.json(429, ""));

        assertThat(client.getAll(rig.deadlineIn(Duration.ofMillis(250)))).isEqualTo(new RateLimited<>());
        assertThat(rig.waiter.entries()).isZero();
    }

    @Test
    void aCommandDeadlineJustAfterTheNextRetryLetsItGoOn() throws Exception {
        BridgeClient client = rig.client(timings(Duration.ofSeconds(5)));
        warm(client, FakeBridge.json(429, ""), FakeBridge.json(200, OK));
        Instant start = rig.clock.instant();
        Deadline deadline = rig.deadlineIn(Duration.ofMillis(251));

        Future<BridgeResult<JsonNode>> call = rig.async(() -> client.getAll(deadline));
        rig.waiter.awaitEntries(1);
        rig.clock.advance(Duration.ofMillis(250));

        assertThat(rig.waiter.untils()).containsExactly(start.plusMillis(250));
        // One millisecond is left for the second attempt, so it may well run out of time; it is not "rate limited".
        assertThat(result(call)).isNotEqualTo(new RateLimited<>());
    }

    @Test
    void anInterruptDuringTheBackoffEndsTheCall() throws Exception {
        BridgeClient client = rig.client(timings(Duration.ofSeconds(5)));
        rig.fake.enqueue(FakeBridge.json(429, ""));
        CompletableFuture<BridgeResult<JsonNode>> outcome = new CompletableFuture<>();
        Thread caller = Thread.ofVirtual().start(() -> {
            try {
                outcome.complete(client.getAll(rig.farDeadline()));
            } catch (InterruptedException e) {
                outcome.completeExceptionally(e);
            }
        });
        rig.waiter.awaitParked(1);

        caller.interrupt();

        try {
            outcome.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
            throw new AssertionError("The interrupted call returned a result");
        } catch (ExecutionException e) {
            assertThat(e.getCause()).isInstanceOf(InterruptedException.class);
        }
    }
}
