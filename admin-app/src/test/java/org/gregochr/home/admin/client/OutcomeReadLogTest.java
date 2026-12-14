package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.testing.FakeService;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * What the app logs when it reads one command's outcome: a command the service no longer holds is the expected
 * answer (outcomes are kept for 10 minutes), so a {@code 404} is no failed read; any other failure still is.
 */
class OutcomeReadLogTest {

    private static final String PATH = "/v1/commands/00000000-0000-4000-8000-0000000000a1";

    private final Logger logger = (Logger) LoggerFactory.getLogger(ServiceClient.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Level before;
    private FakeService service;
    private ExecutorService executor;
    private ServiceClient client;

    @BeforeEach
    void listen() throws IOException {
        before = logger.getLevel();
        logger.setLevel(Level.TRACE);
        appender.start();
        logger.addAppender(appender);
        service = new FakeService();
        executor = Executors.newVirtualThreadPerTaskExecutor();
        client = new ServiceClient("hue", service.base(), ServiceClient.httpClient(executor, TestPatience.SOCKET),
            TestPatience.SOCKET);
    }

    @AfterEach
    void stopListening() {
        logger.detachAppender(appender);
        appender.stop();
        logger.setLevel(before);
        executor.close();
        service.close();
    }

    private List<ILoggingEvent> atInfoOrAbove() {
        return appender.list.stream().filter(event -> event.getLevel().isGreaterOrEqual(Level.INFO)).toList();
    }

    @Test
    void anUnknownCommandIsTheAnswerAndIsLoggedAtDebugOnly() {
        service.script(request -> FakeService.json(404, "{\"type\":\"urn:home-control:problem:not-found\"}"));

        Read<?> result = client.getOutcome(PATH, "command");

        assertThat(result).isEqualTo(new Read.Missing<>("status 404"));
        assertThat(atInfoOrAbove()).isEmpty();
        assertThat(appender.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.DEBUG);
    }

    @Test
    void aNotFoundIsNotAFailingReadSoTheNextGoodReadSaysNothingAboutRecovery() {
        AtomicInteger asked = new AtomicInteger();
        service.script(request -> asked.getAndIncrement() == 0
            ? FakeService.json(404, "{}") : FakeService.json(200, "{\"commandId\":\"x\"}"));

        client.getOutcome(PATH, "command");
        Read<?> second = client.getOutcome(PATH, "command");

        assertThat(second).isInstanceOf(Read.Got.class);
        assertThat(atInfoOrAbove()).isEmpty();
    }

    @Test
    void anyOtherFailureOfTheReadIsStillLoggedAsAFailedRead() {
        service.script(request -> FakeService.json(500, "{}"));

        Read<?> result = client.getOutcome(PATH, "command");

        assertThat(result).isEqualTo(new Read.Missing<>("status 500"));
        assertThat(atInfoOrAbove()).extracting(ILoggingEvent::getFormattedMessage)
            .containsExactly("The hue command read failed: status 500");
    }
}
