package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Reading the lights out of a {@code GET light} answer, and the light call whose body is built when it is sent. */
class LightReadsTest {

    private static final String OK = "{\"errors\":[],\"data\":[]}";
    private static final Duration LIGHT = Duration.ofMillis(100);

    private ClientRig rig;

    @BeforeEach
    void start() throws Exception {
        rig = ClientRig.start();
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private static JsonNode json(String text) {
        return BridgeJson.mapper().readTree(text);
    }

    private static JsonNode body(Instant sentAt) {
        return json("{\"dynamics\":{\"duration\":" + sentAt.toEpochMilli() % 100_000 + "}}");
    }

    @Test
    void everyLightOfTheAnswerIsReadInOrderWithItsCapabilities() {
        List<Light> lights = Lights.read(json("{\"errors\":[],\"data\":[{\"id\":\"a\",\"type\":\"light\","
            + "\"on\":{\"on\":true},\"dimming\":{\"brightness\":40.5},\"color_temperature\":{\"mirek\":300,"
            + "\"mirek_valid\":true},\"color\":{\"xy\":{\"x\":0.3,\"y\":0.4}},\"effects\":{\"status\":\"candle\"}},"
            + "{\"id\":\"b\",\"type\":\"light\",\"on\":{\"on\":false}}]}"));

        assertThat(lights).extracting(Light::id).containsExactly("a", "b");
        assertThat(lights.get(0).dimming().brightness()).isEqualTo(40.5);
        assertThat(lights.get(0).colorTemperature().mirek()).isEqualTo(300);
        assertThat(lights.get(0).color().xy()).isEqualTo(new Xy(0.3, 0.4));
        assertThat(lights.get(0).effects().status()).isEqualTo("candle");
        assertThat(lights.get(1).dimming()).isNull();
    }

    @Test
    void aLightThatDoesNotFitIsLeftOutAndTheRestAreStillRead() {
        List<Light> lights = Lights.read(json("{\"data\":[{\"id\":\"a\",\"dimming\":[1]},{\"id\":\"b\"}]}"));
        assertThat(lights).extracting(Light::id).containsExactly("b");
    }

    @Test
    void anAnswerWithNoDataHasNoLights() {
        assertThat(Lights.read(json("{\"errors\":[]}"))).isEmpty();
    }

    @Test
    void aBodyBuiltFromTheMomentTheLimiterGaveTheTurnSeesTheTimeAfterTheWait() throws Exception {
        BridgeClient client = rig.client(ClientRig.patientTimings(Duration.ofSeconds(20)),
            rig.limiter(Duration.ofSeconds(1), LIGHT));
        rig.fake.enqueue(FakeBridge.json(200, OK), FakeBridge.json(200, OK));
        Instant start = rig.clock.instant();
        assertThat(client.putLight("l1", json("{}"), rig.farDeadline())).isInstanceOf(Ok.class);
        List<Instant> seen = new ArrayList<>();

        Future<BridgeResult<JsonNode>> call = rig.async(() -> client.putLight("l2", () -> {
            Instant sentAt = rig.clock.instant();
            seen.add(sentAt);
            return body(sentAt);
        }, rig.farDeadline()));
        rig.waiter.awaitUntilRecorded(start.plus(LIGHT));
        assertThat(seen).as("the body is not built while the call waits at the limiter").isEmpty();
        rig.clock.advance(LIGHT);

        assertThat(call.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isInstanceOf(Ok.class);
        assertThat(seen).containsExactly(start.plus(LIGHT));
        FakeBridge.Recorded sent = rig.fake.requests().get(1);
        assertThat(sent.method()).isEqualTo("PUT");
        assertThat(sent.path()).isEqualTo("/clip/v2/resource/light/l2");
        assertThat(sent.body()).isEqualTo(body(start.plus(LIGHT)).toString());
    }

    @Test
    void aRateLimitedRetryBuildsTheBodyAgainFromTheLaterTime() throws Exception {
        BridgeClient client = rig.client(ClientRig.patientTimings(Duration.ofSeconds(20)));
        rig.fake.enqueue(FakeBridge.json(429, ""), FakeBridge.json(200, OK));
        Instant start = rig.clock.instant();
        List<Instant> seen = new ArrayList<>();

        Future<BridgeResult<JsonNode>> call = rig.async(() -> client.putLight("l1", () -> {
            Instant sentAt = rig.clock.instant();
            seen.add(sentAt);
            return body(sentAt);
        }, rig.farDeadline()));
        rig.waiter.awaitEntries(1);
        rig.clock.advance(Duration.ofMillis(250));

        assertThat(call.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isInstanceOf(Ok.class);
        assertThat(seen).containsExactly(start, start.plusMillis(250));
        assertThat(rig.fake.requests()).extracting(FakeBridge.Recorded::body).containsExactly(
            body(start).toString(), body(start.plusMillis(250)).toString());
    }

    @Test
    void aLightIdThatIsNotSafeInAPathIsRefusedBeforeAnyCall() {
        BridgeClient client = rig.client(ClientRig.patientTimings(Duration.ofSeconds(20)));
        assertThatIllegalArgumentException().isThrownBy(() -> client.putLight("a/b", () -> body(rig.clock.instant()),
            rig.farDeadline()));
        assertThat(rig.fake.requests()).isEmpty();
    }
}
