package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.hue.bridge.BridgeResult.RateLimited;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Stage;
import org.gregochr.home.hue.bridge.BridgeResult.TimedOut;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.gregochr.home.platform.core.testing.AdvancingWaiter;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Opening the event stream: what the request looks like and how each way it can go wrong is typed. */
class StreamOpenerTest {

    private final ManualClock clock = new ManualClock();
    private final CountDownLatch release = new CountDownLatch(1);
    private final EventBuffer buffer = new EventBuffer(10, new AdvancingWaiter(clock), clock);
    private final EventStreamSubscriber subscriber = new EventStreamSubscriber(buffer, 10_000);
    private ClientRig rig;

    @BeforeEach
    void start() throws Exception {
        rig = ClientRig.start();
    }

    @AfterEach
    void stop() {
        release.countDown();
        subscriber.cancel();
        rig.close();
    }

    private BridgeResult<JsonNode> open(BridgeTimings timings) throws InterruptedException {
        return rig.client(timings).streamOpener().open(subscriber);
    }

    @Test
    void aStreamIsOpenedWithTheKeyAndTheEventStreamAcceptHeader() throws Exception {
        FakeStream stream = new FakeStream();
        rig.fake.enqueueAt(FakeStream.PATH, stream.reply());

        BridgeResult<JsonNode> result = open(ClientRig.timings(Duration.ofSeconds(20)));

        assertThat(result).isInstanceOf(Ok.class);
        FakeBridge.Recorded request = rig.fake.requestsTo(FakeStream.PATH).get(0);
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.headers()).containsEntry("hue-application-key", ClientRig.APP_KEY)
            .containsEntry("accept", "text/event-stream");
    }

    @Test
    void theBodyIsReadByTheSubscriberAfterTheCallHasReturned() throws Exception {
        FakeStream stream = new FakeStream();
        rig.fake.enqueueAt(FakeStream.PATH, stream.reply());
        open(ClientRig.timings(Duration.ofSeconds(20)));

        stream.pushEvent(MonitorRig.brightnessEvent(FakeIds.LIGHT_1, 5.0));

        assertThat(buffer.awaitSize(1, Duration.ofSeconds(20))).isTrue();
    }

    @Test
    void aBridgeThatIsBootingIsUnreachable() throws Exception {
        rig.fake.enqueueAt(FakeStream.PATH, FakeBridge.json(503, ""));

        assertThat(open(ClientRig.timings(Duration.ofSeconds(20))))
            .isEqualTo(new Unreachable<JsonNode>(Reason.BOOTING));
    }

    @Test
    void anAnswerOf429IsRateLimited() throws Exception {
        rig.fake.enqueueAt(FakeStream.PATH, FakeBridge.json(429, ""));

        assertThat(open(ClientRig.timings(Duration.ofSeconds(20)))).isEqualTo(new RateLimited<JsonNode>());
    }

    @Test
    void anyOtherStatusIsABridgeErrorWithThatStatus() throws Exception {
        rig.fake.enqueueAt(FakeStream.PATH, FakeBridge.json(403, ""));

        assertThat(open(ClientRig.timings(Duration.ofSeconds(20))))
            .isEqualTo(new BridgeErrors<JsonNode>(403, List.of()));
    }

    @Test
    void aSuccessThatIsNotA200IsNotAStream() throws Exception {
        rig.fake.enqueueAt(FakeStream.PATH, FakeBridge.json(204, ""));

        assertThat(open(ClientRig.timings(Duration.ofSeconds(20)))).isInstanceOf(BridgeErrors.class);
    }

    @Test
    void headersThatNeverArriveTimeOutOnTheCallsOwnDeadline() throws Exception {
        rig.fake.enqueueAt(FakeStream.PATH, FakeBridge.holdUntil(release, FakeBridge.json(200, "")));

        assertThat(open(ClientRig.timings(Duration.ofMillis(300))))
            .isEqualTo(new TimedOut<JsonNode>(Stage.REQUEST, true));
    }

    @Test
    void aClosedPortIsAConnectionRefused() throws Exception {
        BridgeTimings timings = ClientRig.timings(Duration.ofSeconds(20));
        BridgeClient client = new BridgeClient(rig.httpClients(timings),
            new BridgeEndpoint(URI.create("https://127.0.0.1:1"), new AppKey(ClientRig.APP_KEY)), timings, clock,
            new FixedRandom(0.5), rig.freeLimiter(), rig.waiter);

        try {
            assertThat(client.streamOpener().open(subscriber))
                .isEqualTo(new Unreachable<JsonNode>(Reason.CONNECT_REFUSED));
        } finally {
            client.close();
        }
    }

    @Test
    void aBridgeOfTheWrongIdentityIsATlsFailure() throws Exception {
        BridgeTimings timings = ClientRig.timings(Duration.ofSeconds(20));
        BridgeTrust wrongBridge = new BridgeTrust(BridgeSettings.of("127.0.0.1", "1111111111111111", null), rig.clock,
            List.of(rig.root.certificate()));
        BridgeClient client = rig.client(timings, rig.freeLimiter(), 0.5, wrongBridge);

        assertThat(client.streamOpener().open(subscriber)).isEqualTo(new Unreachable<JsonNode>(Reason.TLS));
    }

    @Test
    void anInterruptCancelsTheOpenAndIsRethrown() throws Exception {
        rig.fake.enqueueAt(FakeStream.PATH, FakeBridge.holdUntil(release, FakeBridge.json(200, "")));
        BridgeClient client = rig.client(ClientRig.timings(Duration.ofSeconds(20)));
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread caller = new Thread(() -> {
            try {
                client.streamOpener().open(subscriber);
            } catch (InterruptedException e) {
                thrown.set(e);
            }
        });
        caller.start();
        rig.fake.awaitRequestsTo(FakeStream.PATH, 1);

        caller.interrupt();
        caller.join(Duration.ofSeconds(20));

        assertThat(caller.isAlive()).isFalse();
        assertThat(thrown.get()).isInstanceOf(InterruptedException.class);
    }
}
