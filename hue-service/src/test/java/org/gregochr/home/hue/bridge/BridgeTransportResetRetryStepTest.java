package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.stream.Stream;

import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.hue.bridge.BridgeResult.Stage;
import org.gregochr.home.hue.bridge.BridgeResult.TimedOut;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * The one retry after a connection reset is bound by the deadline of the call, so it gets only what is left of it, on
 * the monotonic ticker. Each test steps the wall clock by an hour, forwards or backwards, while the first attempt is
 * in flight (a ticker coupled to the manual clock moves with {@code advance} and not with {@code jumpTo}).
 */
class BridgeTransportResetRetryStepTest {

    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration LIMIT = TestPatience.SOCKET;

    private ClientRig rig;
    private BridgeHttpClients clients;
    private BridgeTransport transport;
    /** A PUT, which the JDK's HTTP client never retries by itself, so that the one retry seen is the transport's. */
    private final BridgeRequest request = new BridgeRequest("PUT", "/clip/v2/resource/light/l1", "{}",
        CallClass.LIGHT);

    @BeforeEach
    void start() throws Exception {
        rig = ClientRig.startSteppable();
        clients = BridgeHttpClients.create(rig.trust(null), Duration.ofSeconds(2));
        transport = new BridgeTransport(clients.command(),
            new BridgeEndpoint(rig.fake.base(), new AppKey(ClientRig.APP_KEY)), 1_000_000);
    }

    @AfterEach
    void stop() {
        clients.close();
        rig.close();
    }

    static Stream<Duration> steps() {
        return Stream.of(HOUR, HOUR.negated());
    }

    private Deadline limit() {
        return Deadline.after(rig.clock.ticker(), LIMIT);
    }

    @ParameterizedTest
    @MethodSource("steps")
    void aStepOfTheWallClockDuringTheFirstAttemptLeavesTheRetryItsWholeRemainingTime(Duration step)
            throws Exception {
        rig.fake.enqueue(exchange -> {
            rig.clock.jumpTo(rig.clock.instant().plus(step));
            exchange.close();
        }, FakeBridge.json(200, "{\"errors\":[],\"data\":[]}"));

        BridgeResult<JsonNode> result = transport.send(request, limit(), true);

        assertThat(result).isInstanceOf(Ok.class);
        assertThat(rig.fake.requests()).hasSize(2);
    }

    @ParameterizedTest
    @MethodSource("steps")
    void aRetryWhoseDeadlineHasExactlyPassedAfterTheFirstAttemptIsNotSent(Duration step) throws Exception {
        rig.fake.enqueue(exchange -> {
            rig.clock.jumpTo(rig.clock.instant().plus(step));
            rig.clock.advance(LIMIT);
            exchange.close();
        }, FakeBridge.json(200, "{\"errors\":[],\"data\":[]}"));

        BridgeResult<JsonNode> result = transport.send(request, limit(), true);

        assertThat(result).isEqualTo(new TimedOut<JsonNode>(Stage.REQUEST, true));
        assertThat(rig.fake.requests()).as("the retry had no time left, so nothing was sent").hasSize(1);
    }
}
