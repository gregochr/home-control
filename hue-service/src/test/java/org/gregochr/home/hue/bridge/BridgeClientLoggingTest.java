package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import ch.qos.logback.classic.Level;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.testing.TestPki;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The app key and the bridge's certificate subject never reach a log line, at DEBUG or TRACE. */
class BridgeClientLoggingTest {

    private static final String OK = "{\"errors\":[],\"data\":[]}";

    private static void assertNoSecrets(LogCapture logs) {
        assertThat(logs.events()).as("something was logged, so the test can fail").isNotEmpty();
        assertThat(logs.everything()).allSatisfy(line -> assertThat(line)
            .doesNotContain(ClientRig.APP_KEY).doesNotContain("hue-application-key")
            .doesNotContain(ClientRig.BRIDGE_ID));
    }

    @Test
    void theKeyAppearsInNoLogLineWhateverHappensToTheCall() throws Exception {
        try (ClientRig rig = ClientRig.start(); LogCapture logs = LogCapture.ofRoot()) {
            JsonNode body = BridgeJson.mapper().readTree("{\"on\":{\"on\":true}}");
            BridgeClient client = rig.client(ClientRig.timings(Duration.ofMillis(300)));
            CountDownLatch gone = new CountDownLatch(1);
            rig.fake.enqueue(FakeBridge.json(200, OK), FakeBridge.json(401, ""),
                FakeBridge.json(200, "{\"errors\":[{\"description\":\"nope\"}]}"), FakeBridge.stall(gone),
                FakeBridge.json(503, ""));

            client.getAll(rig.farDeadline());
            client.putGroupedLight("g1", body, rig.farDeadline());
            client.putLight("l1", body, rig.farDeadline());
            client.getAll(rig.farDeadline());
            client.getAll(rig.farDeadline());
            TestPki.Issued stranger = TestPki.root("Stranger");
            BridgeTrust distrust = new BridgeTrust(BridgeSettings.of("127.0.0.1", ClientRig.BRIDGE_ID, null),
                rig.clock, List.of(stranger.certificate()));
            rig.client(ClientRig.timings(TestPatience.SOCKET), rig.freeLimiter(), 0.5, distrust)
                .getAll(rig.farDeadline());

            assertNoSecrets(logs);
            assertThat(logs.events()).anySatisfy(event -> assertThat(event.getLevel()).isEqualTo(Level.WARN));
        }
    }

    @Test
    void aRejectedLeafLogsItsIssuerAndKeyHashButNeverItsSubject() throws Exception {
        try (ClientRig rig = ClientRig.start(); LogCapture logs = LogCapture.ofRoot()) {
            TestPki.Issued stranger = TestPki.root("Stranger");
            BridgeTrust distrust = new BridgeTrust(BridgeSettings.of("127.0.0.1", ClientRig.BRIDGE_ID, null),
                rig.clock, List.of(stranger.certificate()));

            rig.client(ClientRig.timings(TestPatience.SOCKET), rig.freeLimiter(), 0.5, distrust)
                .getAll(rig.farDeadline());

            assertNoSecrets(logs);
            assertThat(logs.everything()).anySatisfy(line -> assertThat(line)
                .contains(SpkiPin.hashOf(rig.leaf.certificate())).contains("CN=Stand-in Root"));
        }
    }
}
