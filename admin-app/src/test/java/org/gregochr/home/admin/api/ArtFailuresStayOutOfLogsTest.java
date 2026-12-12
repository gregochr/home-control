package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import org.gregochr.home.admin.client.ArtRelay;
import org.gregochr.home.admin.client.ScriptedArtRelay;
import org.gregochr.home.admin.config.AdminApplication;
import org.gregochr.home.admin.testing.LogCapture;
import org.gregochr.home.admin.testing.LogLeaks;
import org.gregochr.home.admin.testing.Pictures;
import org.gregochr.home.admin.testing.StubSourceConfig;
import org.gregochr.home.admin.testing.Wire;
import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * Every way the relay can fail answers an empty 404 with exactly one sandbox policy and one {@code no-store}, and none
 * of them writes an art id to a log, with the root logger at TRACE (STEP-8 8d). The exchange with sonos-service is
 * scripted, so each failure is exactly the one named: a timeout, the memory of that timeout, a body over the cap, no
 * free slot, and an exception from the exchange, which must never leave the relay as a 500 and an error dispatch
 * (that dispatch would answer with the page's headers and Spring would log its query). Every request is read to the
 * end of its socket and a sentinel closes each run.
 */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(classes = AdminApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "server.port=0")
@Import({StubSourceConfig.class, ScriptedArtRelay.class})
class ArtFailuresStayOutOfLogsTest {

    private static final String ID = "7b7b2d2d8f8f0a0a";
    private static final String SANDBOX = "default-src 'none'; sandbox";
    private static final String SENTINEL = "/art/sonos/rooms/sentinel_probe";

    @Autowired
    private ScriptedArtRelay.Exchanges exchanges;

    @LocalServerPort
    private int port;

    private LogCapture logs;

    @BeforeEach
    void listenAtEveryLevel() {
        exchanges.reset();
        logs = new LogCapture(Logger.ROOT_LOGGER_NAME, Level.TRACE);
    }

    @AfterEach
    void stopListening() {
        exchanges.reset();
        logs.close();
    }

    private Wire.Answer ask(String key) throws IOException {
        return Wire.send(port, "GET", "/art/sonos/rooms/" + key + "?v=" + ID, "");
    }

    private static void assertEmptyNotFoundWithOneOfEachHeader(Wire.Answer answer) {
        assertThat(answer.status()).isEqualTo(404);
        assertThat(answer.body()).isEmpty();
        assertThat(answer.all("Content-Security-Policy")).containsExactly(SANDBOX);
        assertThat(answer.all("Cache-Control")).containsExactly("no-store");
        assertThat(answer.headers()).doesNotContainKeys("Content-Type", "ETag");
    }

    private void fenceAndCheck() throws IOException {
        Wire.send(port, "GET", SENTINEL + "?v=" + ID, "");
        LogLeaks.awaitSentinel(logs, SENTINEL);
        LogLeaks.assertNoneLogged(logs, ID);
    }

    @Test
    void aTimeoutAndTheMemoryOfItAreEmptyNotFoundsAndLogNoId() throws IOException {
        exchanges.answerWith(new Exchange.TimedOut());

        assertEmptyNotFoundWithOneOfEachHeader(ask("timeout_probe"));
        assertEmptyNotFoundWithOneOfEachHeader(ask("timeout_probe"));

        assertThat(exchanges.calls()).as("the second was answered from the memory of the timeout").isEqualTo(1);
        fenceAndCheck();
    }

    @Test
    void aBodyOverTheCapIsAnEmptyNotFoundAndLogsNoId() throws IOException {
        exchanges.answerWith(new Exchange.TooLarge(200, ArtRelay.MAX_BODY_BYTES));

        assertEmptyNotFoundWithOneOfEachHeader(ask("large_probe"));

        fenceAndCheck();
    }

    @Test
    void aRelayWithNoFreeSlotIsAnEmptyNotFoundAndLogsNoId() throws Exception {
        exchanges.hold();
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<CompletableFuture<Wire.Answer>> held = new ArrayList<>();
            for (int n = 0; n < ArtRelay.SLOTS; n++) {
                String key = "held_probe_" + n;
                held.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        return ask(key);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }, threads));
            }
            exchanges.awaitCalls(ArtRelay.SLOTS);

            assertEmptyNotFoundWithOneOfEachHeader(ask("busy_probe"));

            assertThat(exchanges.calls()).as("the fifth made no call").isEqualTo(ArtRelay.SLOTS);
            exchanges.answerWithJpeg(Pictures.jpeg(), "\"" + ID + "\"");
            exchanges.release();
            for (CompletableFuture<Wire.Answer> each : held) {
                assertThat(each.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS).status()).isEqualTo(200);
            }
        }
        fenceAndCheck();
    }

    @Test
    void anExceptionFromTheExchangeIsAnEmptyNotFoundNotA500AndLogsNoId() throws IOException {
        exchanges.throwing(new IllegalStateException("boom " + ID));
        assertEmptyNotFoundWithOneOfEachHeader(ask("boom_probe"));

        exchanges.throwing(new CancellationException("cancelled " + ID));
        assertEmptyNotFoundWithOneOfEachHeader(ask("cancel_probe"));

        fenceAndCheck();
        assertThat(logs.events()).extracting(ILoggingEvent::getLoggerName)
            .as("no error dispatch reached Spring MVC, which would log the query")
            .doesNotContain("org.springframework.web.servlet.DispatcherServlet");
        assertThat(logs.messages()).as("the reason is fixed and the exception is never printed")
            .contains("Art not relayed: error (java.lang.IllegalStateException)",
                "Art not relayed: error (java.util.concurrent.CancellationException)")
            .noneMatch(message -> message.contains("boom ") || message.contains("cancelled "));
    }
}
