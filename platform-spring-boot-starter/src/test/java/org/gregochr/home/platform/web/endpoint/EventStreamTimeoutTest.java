package org.gregochr.home.platform.web.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.web.fixture.LampController;
import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.gregochr.home.platform.web.fixture.SseClient;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/** An event stream has no timeout of its own: the container's async timeout must not end it. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "spring.mvc.async.request-timeout=1s")
@Import(ManualTime.class)
class EventStreamTimeoutTest {

    @LocalServerPort
    private int port;

    /** The context is shared by every run in a JVM, so each run reports a value the store has not seen. */
    private static final AtomicInteger RUNS = new AtomicInteger();

    @Autowired
    private CommandQueues queues;

    @Test
    void theStreamOutlivesTheAsyncRequestTimeout() throws Exception {
        try (SseClient client = SseClient.open(port, null)) {
            assertThat(client.status()).isEqualTo(200);
            client.nextEvent();
            // The 2 s is how long the stream must stay open past the async request timeout, a span the test
            // needs whatever the patience is, so it is not patience; only the limit on it is.
            await().during(Duration.ofSeconds(2)).atMost(TestPatience.NETWORK).until(() -> !client.ended());
            queues.updateReported(LampController.lamp("hall"), Map.of("power", "v" + RUNS.incrementAndGet()));
            SseClient.Frame frame = client.nextEvent();
            assertThat(frame.data()).contains("\"type\":\"state\"").contains("lamps/hall");
        }
    }
}
