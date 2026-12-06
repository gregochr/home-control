package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.junit.jupiter.api.Test;

/** The little classes that have little to say each: results, the endpoint, the HTTP clients and the waiter. */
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

        assertThat(clients.command().awaitTermination(Duration.ofSeconds(20))).isTrue();
        assertThat(clients.stream().awaitTermination(Duration.ofSeconds(20))).isTrue();
    }

    @Test
    void theClockWaiterDoesNotWaitForAMomentThatHasPassed() throws Exception {
        ManualClock clock = new ManualClock();
        ClockWaiter waiter = new ClockWaiter(clock);
        ReentrantLock lock = new ReentrantLock();
        Condition condition = lock.newCondition();
        lock.lock();
        try {
            assertThat(waiter.awaitUntil(condition, clock.instant())).isFalse();
            assertThat(waiter.awaitUntil(condition, clock.instant().minusSeconds(1))).isFalse();
        } finally {
            lock.unlock();
        }
    }

    @Test
    void theClockWaiterReturnsFalseWhenTheTimeRunsOut() throws Exception {
        ManualClock clock = new ManualClock();
        ClockWaiter waiter = new ClockWaiter(clock);
        ReentrantLock lock = new ReentrantLock();
        Condition condition = lock.newCondition();
        lock.lock();
        try {
            // The manual clock never moves, so the 30 ms of real waiting ends by the condition's own timeout.
            assertThat(waiter.awaitUntil(condition, clock.instant().plusMillis(30))).isFalse();
        } finally {
            lock.unlock();
        }
    }

    @Test
    void theClockWaiterReturnsTrueWhenItIsSignalled() throws Exception {
        ManualClock clock = new ManualClock();
        ClockWaiter waiter = new ClockWaiter(clock);
        ReentrantLock lock = new ReentrantLock();
        Condition condition = lock.newCondition();
        Instant farAway = clock.instant().plus(Duration.ofHours(1));
        java.util.concurrent.CompletableFuture<Boolean> result = new java.util.concurrent.CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            lock.lock();
            try {
                result.complete(waiter.awaitUntil(condition, farAway));
            } catch (InterruptedException e) {
                result.completeExceptionally(e);
            } finally {
                lock.unlock();
            }
        });

        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(20)).until(() -> {
            lock.lock();
            try {
                return lock.hasWaiters(condition);
            } finally {
                lock.unlock();
            }
        });
        lock.lock();
        try {
            condition.signalAll();
        } finally {
            lock.unlock();
        }

        assertThat(result.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
    }
}
