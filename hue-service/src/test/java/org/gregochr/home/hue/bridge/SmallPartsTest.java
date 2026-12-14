package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.testing.TestPki;
import org.junit.jupiter.api.Test;

/** The little classes that have little to say each: results, the endpoint and the HTTP clients. */
class SmallPartsTest {

    private static final String BRIDGE_ID = "0000000000000000";

    @Test
    void bridgeErrorsCopyTheirDescriptions() {
        List<String> descriptions = new ArrayList<>(List.of("one"));

        BridgeErrors<String> errors = new BridgeErrors<>(400, descriptions);
        descriptions.add("two");

        assertThat(errors.descriptions()).containsExactly("one");
    }

    @Test
    void theEndpointIsHttpsOnTheBridgesAddress() {
        BridgeEndpoint endpoint = BridgeEndpoint.of(BridgeSettings.of("192.0.2.10", BRIDGE_ID, null),
            new AppKey("k"));

        assertThat(endpoint.base()).hasToString("https://192.0.2.10");
        assertThat(endpoint.resolve("/clip/v2/resource")).hasToString("https://192.0.2.10/clip/v2/resource");
    }

    @Test
    void anIpv6AddressIsPutInBrackets() {
        BridgeEndpoint endpoint = BridgeEndpoint.of(BridgeSettings.of("2001:db8::1", BRIDGE_ID, null),
            new AppKey("k"));

        assertThat(endpoint.base()).hasToString("https://[2001:db8::1]");
    }

    @Test
    void theEndpointNeverShowsTheKeyInItsToString() {
        BridgeEndpoint endpoint = BridgeEndpoint.of(BridgeSettings.of("192.0.2.10", BRIDGE_ID, null),
            new AppKey("test-app-key-0000"));

        assertThat(endpoint.toString()).doesNotContain("test-app-key-0000");
    }

    @Test
    void bothHttpClientsAreHttp11WithTheConnectTimeoutAndNoRequestTimeout() throws Exception {
        TestPki.Issued root = TestPki.root("Stand-in Root");
        BridgeTrust trust = new BridgeTrust(BridgeSettings.of("192.0.2.1", BRIDGE_ID, null), new ManualClock(),
            List.of(root.certificate()));

        try (BridgeHttpClients clients = BridgeHttpClients.create(trust, Duration.ofMillis(1_500))) {
            for (HttpClient client : List.of(clients.command(), clients.stream())) {
                assertThat(client.version()).isEqualTo(HttpClient.Version.HTTP_1_1);
                assertThat(client.connectTimeout()).contains(Duration.ofMillis(1_500));
                assertThat(client.sslContext()).isNotNull();
            }
            assertThat(clients.command()).isNotSameAs(clients.stream());
        }
    }

    @Test
    void closingTheClientsStopsThem() throws Exception {
        TestPki.Issued root = TestPki.root("Stand-in Root");
        BridgeTrust trust = new BridgeTrust(BridgeSettings.of("192.0.2.1", BRIDGE_ID, null), new ManualClock(),
            List.of(root.certificate()));
        BridgeHttpClients clients = BridgeHttpClients.create(trust, Duration.ofSeconds(1));

        clients.close();

        assertThat(clients.command().awaitTermination(TestPatience.NETWORK)).isTrue();
        assertThat(clients.stream().awaitTermination(TestPatience.NETWORK)).isTrue();
    }
}
