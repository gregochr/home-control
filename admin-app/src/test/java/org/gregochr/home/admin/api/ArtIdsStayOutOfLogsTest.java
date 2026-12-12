package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.AppenderBase;
import org.gregochr.home.admin.config.AdminApplication;
import org.gregochr.home.admin.testing.FakeService;
import org.gregochr.home.admin.testing.Pictures;
import org.gregochr.home.admin.testing.StubSourceConfig;
import org.gregochr.home.admin.testing.Wire;
import org.gregochr.home.platform.core.testing.Eventually;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * An art id never reaches a log line, at any level. The art relay is a servlet of its own, so Spring MVC never sees
 * the URL (it would print the path, the query and the handler's arguments at DEBUG and TRACE), and the starter's
 * request line logs the path of a request and never its query, which is where the id is. This sends art requests
 * through the whole app, every kind of answer, with every logger at TRACE, and reads everything that was logged.
 */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(classes = AdminApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "server.port=0")
@Import(StubSourceConfig.class)
class ArtIdsStayOutOfLogsTest {

    private static final String ID = "5a5a3c3c9e9e1b1b";
    private static final String OTHER_ID = "c4d4e4f4a1b1c1d1";
    private static final String KEY = "art_probe";
    private static final FakeService SONOS = start();

    private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    private final Capture appender = new Capture();
    private Level before;

    @LocalServerPort
    private int port;

    /** Server threads log while the test reads, so the list is one that can be read at any time. */
    private static final class Capture extends AppenderBase<ILoggingEvent> {
        private final List<ILoggingEvent> list = new CopyOnWriteArrayList<>();

        @Override
        protected void append(ILoggingEvent event) {
            list.add(event);
        }
    }

    private static boolean isRequestLine(ILoggingEvent event) {
        return event.getLoggerName().endsWith("ClientIdFilter");
    }

    /** The request line is written as the response ends, so a test waits for the lines of the requests it sent. */
    private void awaitRequestLines(int count) {
        Eventually.await(count + " request lines", () -> appender.list.stream().filter(
            ArtIdsStayOutOfLogsTest::isRequestLine).count() >= count);
    }

    private static FakeService start() {
        try {
            FakeService service = new FakeService();
            service.script(request -> switch (request.path()) {
                case "/v1/rooms/art_probe/art" -> FakeService.bytes(200, Map.of("Content-Type", "image/jpeg",
                    "ETag", "\"" + ID + "\""), Pictures.jpeg());
                case "/v1/favourites/art_probe/art" -> FakeService.bytes(200, Map.of("Content-Type", "text/html"),
                    Pictures.jpeg());
                default -> FakeService.status(404);
            });
            return service;
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @DynamicPropertySource
    static void sonosIsTheStandIn(DynamicPropertyRegistry registry) {
        registry.add("admin.sonos-url", () -> SONOS.base().toString());
    }

    @AfterAll
    static void stopTheStandIn() {
        SONOS.close();
    }

    @BeforeEach
    void listenAtEveryLevel() {
        before = root.getLevel();
        root.setLevel(Level.TRACE);
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void stopListening() {
        root.detachAppender(appender);
        appender.stop();
        root.setLevel(before);
    }

    /** Everything one event holds that a reader of the log could see. */
    private static List<String> textsOf(ILoggingEvent event) {
        List<String> texts = new ArrayList<>();
        texts.add(event.getFormattedMessage());
        texts.add(String.valueOf(event.getMessage()));
        texts.add(event.getLoggerName());
        texts.add(event.getThreadName());
        texts.addAll(event.getMDCPropertyMap().values());
        if (event.getArgumentArray() != null) {
            for (Object argument : event.getArgumentArray()) {
                texts.add(String.valueOf(argument));
            }
        }
        if (event.getKeyValuePairs() != null) {
            event.getKeyValuePairs().forEach(pair -> texts.add(pair.key + "=" + pair.value));
        }
        for (IThrowableProxy proxy = event.getThrowableProxy(); proxy != null; proxy = proxy.getCause()) {
            texts.add(String.valueOf(proxy.getMessage()));
        }
        return texts;
    }

    private void assertNoIdWasLogged() {
        assertThat(appender.list).as("something was logged, so the check can see").isNotEmpty();
        for (ILoggingEvent event : appender.list) {
            List<String> texts = textsOf(event);
            assertThat(texts).as(event.getLoggerName()).noneMatch(text -> text.contains(ID))
                .noneMatch(text -> text.contains(OTHER_ID));
        }
    }

    private void artRequests() throws IOException {
        Wire.send(port, "GET", "/art/sonos/rooms/" + KEY + "?v=" + ID, "");
        Wire.send(port, "GET", "/art/sonos/rooms/" + KEY + "?v=" + OTHER_ID, "");
        Wire.send(port, "HEAD", "/art/sonos/rooms/" + KEY + "?v=" + ID, "");
        Wire.send(port, "GET", "/art/sonos/favourites/" + KEY + "?v=" + ID, "");
        Wire.send(port, "GET", "/art/sonos/favourites/missing?v=" + ID, "");
        Wire.send(port, "GET", "/art/sonos/rooms/Bad_Key?v=" + ID, "");
        Wire.send(port, "GET", "/art/sonos/rooms/" + KEY + "?v=" + ID + "&x=1", "");
        Wire.send(port, "POST", "/art/sonos/rooms/" + KEY + "?v=" + ID, "");
        Wire.send(port, "GET", "/art/sonos/rooms/" + KEY + "?v=" + ID, "Origin: http://evil.example\r\n");
    }

    @Test
    void noArtIdIsLoggedForAnyKindOfAnswerWithEveryLoggerAtTrace() throws IOException {
        artRequests();
        awaitRequestLines(8);

        assertNoIdWasLogged();
    }

    @Test
    void theRequestLineStillLogsThePathAndNeverTheQuery() throws IOException {
        Wire.send(port, "GET", "/art/sonos/rooms/" + KEY + "?v=" + ID, "");
        awaitRequestLines(1);

        assertThat(appender.list).filteredOn(ArtIdsStayOutOfLogsTest::isRequestLine)
            .isNotEmpty().allSatisfy(event -> {
                assertThat(event.getFormattedMessage()).contains("/art/sonos/rooms/" + KEY).doesNotContain("?")
                    .doesNotContain(ID);
                assertThat(textsOf(event)).noneMatch(text -> text.contains(ID));
            });
    }

    @Test
    void theArtServletIsTheOnlyThingMappedUnderArtSoMvcNeverSeesTheUrl() throws IOException {
        Wire.send(port, "GET", "/art/sonos/rooms/" + KEY + "?v=" + ID, "");
        awaitRequestLines(1);

        assertThat(appender.list).extracting(ILoggingEvent::getLoggerName)
            .doesNotContain("org.springframework.web.servlet.DispatcherServlet");
    }

    @Test
    void theCheckWouldSeeAQueryThatSpringMvcLogsSoTheServletIsWhatKeepsTheIdOut() throws IOException {
        Wire.send(port, "GET", "/commands?client=query_probe", "");
        awaitRequestLines(1);

        assertThat(appender.list).as("Spring MVC logs the query of a page it dispatches")
            .anyMatch(event -> textsOf(event).stream().anyMatch(text -> text.contains("query_probe")));
    }
}
