package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** What each call sends and how each answer is typed, over a real TLS handshake to {@link FakeBridge}. */
class BridgeClientCallsTest {

    private static final String PUT_OK = "{\"errors\":[],\"data\":[{\"rid\":\"x\",\"rtype\":\"grouped_light\"}]}";

    private ClientRig rig;
    private BridgeClient client;

    @BeforeEach
    void start() throws Exception {
        rig = ClientRig.start();
        client = rig.client(ClientRig.timings(TestPatience.SOCKET));
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private static JsonNode json(String text) {
        return BridgeJson.mapper().readTree(text);
    }

    @Test
    void theHandshakeWorksOnAnIpLiteralWithoutTheJdkWideHostnameSwitch() throws Exception {
        assertThat(System.getProperty("jdk.internal.httpclient.disableHostnameVerification")).isNull();
        rig.fake.enqueue(FakeBridge.json(200, PUT_OK));

        assertThat(client.getAll(rig.farDeadline())).isInstanceOf(Ok.class);
        assertThat(rig.fake.connections()).isEqualTo(1);
    }

    @Test
    void getAllReadsTheWholeResourceListAndSendsTheKeyAndNoBody() throws Exception {
        rig.fake.enqueue(FakeBridge.json(200, Fixtures.text(Fixtures.RESOURCES)));

        BridgeResult<JsonNode> result = client.getAll(rig.farDeadline());

        assertThat(result).isInstanceOf(Ok.class);
        assertThat(((Ok<JsonNode>) result).body().path("data")).hasSize(
            Fixtures.json(Fixtures.RESOURCES).path("data").size());
        FakeBridge.Recorded request = rig.fake.requests().get(0);
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.path()).isEqualTo("/clip/v2/resource");
        assertThat(request.headers()).containsEntry("hue-application-key", ClientRig.APP_KEY)
            .containsEntry("accept", "application/json").doesNotContainKey("content-type");
        assertThat(request.body()).isEmpty();
    }

    @Test
    void getTypeReadsOneType() throws Exception {
        rig.fake.enqueue(FakeBridge.json(200, "{\"errors\":[],\"data\":[]}"));

        assertThat(client.getType("grouped_light", rig.farDeadline())).isInstanceOf(Ok.class);

        assertThat(rig.fake.requests().get(0).method()).isEqualTo("GET");
        assertThat(rig.fake.requests().get(0).path()).isEqualTo("/clip/v2/resource/grouped_light");
    }

    @Test
    void putGroupedLightSendsTheBodyAsJson() throws Exception {
        rig.fake.enqueue(FakeBridge.json(200, PUT_OK));
        JsonNode body = json("{\"on\":{\"on\":true},\"dimming\":{\"brightness\":42.5}}");

        BridgeResult<JsonNode> result = client.putGroupedLight(FakeIds.GROUPED_ROOM_1, body, rig.farDeadline());

        assertThat(result).isInstanceOf(Ok.class);
        FakeBridge.Recorded request = rig.fake.requests().get(0);
        assertThat(request.method()).isEqualTo("PUT");
        assertThat(request.path()).isEqualTo("/clip/v2/resource/grouped_light/" + FakeIds.GROUPED_ROOM_1);
        assertThat(json(request.body())).isEqualTo(body);
        assertThat(request.headers()).containsEntry("content-type", "application/json")
            .containsEntry("hue-application-key", ClientRig.APP_KEY);
    }

    @Test
    void aBodyBuiltWhenTheCallIsSentIsSentAsJson() throws Exception {
        rig.fake.enqueue(FakeBridge.json(200, PUT_OK));
        JsonNode body = json("{\"dimming\":{\"brightness\":42.5},\"dynamics\":{\"duration\":1000}}");

        BridgeResult<JsonNode> result = client.putGroupedLight(FakeIds.GROUPED_ROOM_1, () -> body,
            rig.farDeadline());

        assertThat(result).isInstanceOf(Ok.class);
        FakeBridge.Recorded request = rig.fake.requests().get(0);
        assertThat(request.path()).isEqualTo("/clip/v2/resource/grouped_light/" + FakeIds.GROUPED_ROOM_1);
        assertThat(json(request.body())).isEqualTo(body);
    }

    @Test
    void aBodySupplierThatReturnsNullDeclinesTheCallAndNothingIsSent() throws Exception {
        BridgeResult<JsonNode> result = client.putGroupedLight(FakeIds.GROUPED_ROOM_1, () -> null,
            rig.farDeadline());

        assertThat(result).isInstanceOf(BridgeResult.Declined.class);
        assertThat(rig.fake.requests()).isEmpty();
    }

    @Test
    void aDeclinedCallGivesItsTurnBackSoTheNextCallDoesNotWaitOutASpacing() throws Exception {
        BridgeLimiter limiter = rig.limiter(Duration.ofSeconds(1), Duration.ofMillis(100));
        BridgeClient spaced = rig.client(ClientRig.timings(TestPatience.SOCKET), limiter);
        rig.fake.enqueue(FakeBridge.json(200, PUT_OK));

        assertThat(spaced.putGroupedLight(FakeIds.GROUPED_ROOM_1, () -> null, rig.farDeadline()))
            .isInstanceOf(BridgeResult.Declined.class);
        java.util.concurrent.Future<BridgeResult<JsonNode>> next = rig.async(() -> spaced.putGroupedLight(
            FakeIds.GROUPED_ROOM_1, () -> json("{}"), rig.farDeadline()));

        assertThat(next.get(TestPatience.SECONDS, java.util.concurrent.TimeUnit.SECONDS)).isInstanceOf(Ok.class);
        assertThat(rig.waiter.entries()).as("the declined call cost no slot").isZero();
    }

    @Test
    void aCallThatWasSentAndResetAndThenDeclinedOnItsRetryIsNotDeclinedAndKeepsItsSlot() throws Exception {
        BridgeLimiter limiter = rig.limiter(Duration.ofSeconds(1), Duration.ofMillis(100));
        BridgeClient spaced = rig.client(ClientRig.timings(TestPatience.SOCKET), limiter);
        rig.fake.enqueue(FakeBridge.closeWithoutAnswer());
        java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();

        BridgeResult<JsonNode> result = spaced.putGroupedLight(FakeIds.GROUPED_ROOM_1,
            () -> asked.incrementAndGet() == 1 ? json("{}") : null, rig.farDeadline());

        assertThat(result).as("the first attempt may have been applied").isEqualTo(
            new Unreachable<>(Reason.RESET));
        assertThat(rig.fake.requests()).hasSize(1);
        java.util.concurrent.Future<BridgeResult<JsonNode>> next = rig.async(() -> spaced.putGroupedLight(
            FakeIds.GROUPED_ROOM_1, () -> json("{}"), rig.farDeadline()));
        rig.waiter.awaitEntries(1);
        assertThat(next.isDone()).as("the sent call's slot was not given back").isFalse();
        rig.fake.enqueue(FakeBridge.json(200, PUT_OK));
        rig.clock.advance(Duration.ofSeconds(1));
        assertThat(next.get(TestPatience.SECONDS, java.util.concurrent.TimeUnit.SECONDS)).isInstanceOf(Ok.class);
    }

    @Test
    void aCallThatIsSentKeepsItsSpacing() throws Exception {
        BridgeLimiter limiter = rig.limiter(Duration.ofSeconds(1), Duration.ofMillis(100));
        BridgeClient spaced = rig.client(ClientRig.timings(TestPatience.SOCKET), limiter);
        rig.fake.enqueue(FakeBridge.json(200, PUT_OK));
        spaced.putGroupedLight(FakeIds.GROUPED_ROOM_1, () -> json("{}"), rig.farDeadline());

        java.util.concurrent.Future<BridgeResult<JsonNode>> next = rig.async(() -> spaced.putGroupedLight(
            FakeIds.GROUPED_ROOM_1, () -> json("{}"), rig.farDeadline()));
        rig.waiter.awaitEntries(1);

        assertThat(next.isDone()).as("the sent call's slot was not refunded").isFalse();
        assertThat(rig.fake.requests()).hasSize(1);
        rig.fake.enqueue(FakeBridge.json(200, PUT_OK));
        rig.clock.advance(Duration.ofSeconds(1));
        assertThat(next.get(TestPatience.SECONDS, java.util.concurrent.TimeUnit.SECONDS)).isInstanceOf(Ok.class);
    }

    @Test
    void theBodySupplierIsAskedAfterTheLimiterHasGivenTheCallItsTurn() throws Exception {
        rig.fake.enqueue(FakeBridge.json(200, PUT_OK));
        java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();

        client.putGroupedLight(FakeIds.GROUPED_ROOM_1, () -> {
            asked.incrementAndGet();
            return json("{}");
        }, rig.farDeadline());

        assertThat(asked).hasValue(1);
    }

    @Test
    void recallSceneSendsAPutToTheScene() throws Exception {
        rig.fake.enqueue(FakeBridge.json(200, PUT_OK));
        JsonNode body = json("{\"recall\":{\"action\":\"active\",\"duration\":10000}}");

        assertThat(client.recallScene(FakeIds.scene(3), body, rig.farDeadline())).isInstanceOf(Ok.class);

        assertThat(rig.fake.requests().get(0).method()).isEqualTo("PUT");
        assertThat(rig.fake.requests().get(0).path()).isEqualTo("/clip/v2/resource/scene/" + FakeIds.scene(3));
        assertThat(json(rig.fake.requests().get(0).body())).isEqualTo(body);
    }

    @Test
    void putLightSendsAPutToTheLight() throws Exception {
        rig.fake.enqueue(FakeBridge.json(200, PUT_OK));
        JsonNode body = json("{\"on\":{\"on\":false}}");

        assertThat(client.putLight(FakeIds.LIGHT_1, body, rig.farDeadline())).isInstanceOf(Ok.class);

        assertThat(rig.fake.requests().get(0).path()).isEqualTo("/clip/v2/resource/light/" + FakeIds.LIGHT_1);
        assertThat(json(rig.fake.requests().get(0).body())).isEqualTo(body);
    }

    @Test
    void anIdOrTypeThatCouldChangeThePathIsRefusedBeforeAnythingIsSent() {
        JsonNode body = json("{}");

        assertThatIllegalArgumentException()
            .isThrownBy(() -> client.putGroupedLight("../light/x", body, rig.farDeadline()));
        assertThatIllegalArgumentException().isThrownBy(() -> client.recallScene("", body, rig.farDeadline()));
        assertThatIllegalArgumentException().isThrownBy(() -> client.putLight("a b", body, rig.farDeadline()));
        assertThatIllegalArgumentException().isThrownBy(() -> client.getType("light?x=1", rig.farDeadline()));
        assertThat(rig.fake.requests()).isEmpty();
    }

    @Test
    void aSuccessfulAnswerWithErrorsIsNotASuccess() throws Exception {
        rig.fake.enqueue(FakeBridge.json(200, "{\"errors\":[{\"description\":\"device unreachable\"}],\"data\":[]}"));

        assertThat(client.putGroupedLight("g1", json("{}"), rig.farDeadline()))
            .isEqualTo(new BridgeErrors<>(200, List.of("device unreachable")));
    }

    @Test
    void aPartialSuccessIsTypedWithItsErrors() throws Exception {
        rig.fake.enqueue(FakeBridge.json(207, "{\"errors\":[{\"description\":\"half\"}],\"data\":[{}]}"));

        assertThat(client.putLight("l1", json("{}"), rig.farDeadline()))
            .isEqualTo(new BridgeErrors<>(207, List.of("half")));
    }

    @Test
    void aNotFoundIsBridgeErrorsWithItsStatus() throws Exception {
        rig.fake.enqueue(FakeBridge.json(404, "{\"errors\":[{\"description\":\"resource not found\"}]}"));

        assertThat(client.recallScene("s1", json("{}"), rig.farDeadline()))
            .isEqualTo(new BridgeErrors<>(404, List.of("resource not found")));
    }

    @Test
    void anUnauthorisedAnswerWithNoBodyIsBridgeErrorsWithStatus401() throws Exception {
        rig.fake.enqueue(FakeBridge.json(401, ""));

        assertThat(client.getAll(rig.farDeadline())).isEqualTo(new BridgeErrors<>(401, List.of()));
    }

    @Test
    void aServerErrorWithNoBodyIsBridgeErrorsWithItsStatus() throws Exception {
        rig.fake.enqueue(FakeBridge.json(500, ""));

        assertThat(client.getAll(rig.farDeadline())).isEqualTo(new BridgeErrors<>(500, List.of()));
    }

    @Test
    void aBridgeThatIsStillBootingIsUnreachableBooting() throws Exception {
        rig.fake.enqueue(FakeBridge.json(503, ""));

        assertThat(client.getAll(rig.farDeadline())).isEqualTo(new Unreachable<>(Reason.BOOTING));
        assertThat(rig.fake.requests()).hasSize(1);
    }

    @Test
    void aBodyOverTheCapFailsAsABridgeError() throws Exception {
        BridgeTimings small = new BridgeTimings(Duration.ofSeconds(2), TestPatience.SOCKET, Duration.ofSeconds(5),
            Duration.ofMillis(250), Duration.ofSeconds(2), 50);
        BridgeClient capped = rig.client(small);
        rig.fake.enqueue(FakeBridge.json(200, "{\"errors\":[],\"data\":[\"" + "x".repeat(200) + "\"]}"));

        assertThat(capped.getAll(rig.farDeadline())).isEqualTo(new BridgeErrors<>(200,
            List.of("The response was larger than the limit of 50 bytes")));
    }

    @Test
    void aBodyJustUnderTheCapIsRead() throws Exception {
        String body = "{\"errors\":[],\"data\":[]}";
        BridgeTimings exact = new BridgeTimings(Duration.ofSeconds(2), TestPatience.SOCKET, Duration.ofSeconds(5),
            Duration.ofMillis(250), Duration.ofSeconds(2), body.length());
        BridgeClient capped = rig.client(exact);
        rig.fake.enqueue(FakeBridge.json(200, body));

        assertThat(capped.getAll(rig.farDeadline())).isInstanceOf(Ok.class);
    }

    @Test
    void theCallsShareOneConnectionWhileTheBridgeKeepsItOpen() throws Exception {
        rig.fake.enqueue(FakeBridge.json(200, PUT_OK), FakeBridge.json(200, PUT_OK));

        assertThat(client.getAll(rig.farDeadline())).isInstanceOf(Ok.class);
        assertThat(client.getAll(rig.farDeadline())).isInstanceOf(Ok.class);

        assertThat(rig.fake.connections()).isEqualTo(1);
    }

    @Test
    void theProductionConstructorBuildsAClientThatCanBeClosedWithoutConnecting() {
        BridgeSettings settings = BridgeSettings.of("192.0.2.1", ClientRig.BRIDGE_ID, null);

        try (BridgeClient production = new BridgeClient(settings, new AppKey(ClientRig.APP_KEY),
                BridgeTimings.defaults(), rig.time(0.5), rig.freeLimiter())) {
            assertThat(production).isNotNull();
        }
    }
}
