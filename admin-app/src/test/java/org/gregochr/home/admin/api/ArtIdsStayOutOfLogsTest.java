package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import org.gregochr.home.admin.config.AdminApplication;
import org.gregochr.home.admin.testing.FakeService;
import org.gregochr.home.admin.testing.LogCapture;
import org.gregochr.home.admin.testing.LogLeaks;
import org.gregochr.home.admin.testing.Pictures;
import org.gregochr.home.admin.testing.StubSourceConfig;
import org.gregochr.home.admin.testing.Wire;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * An art id never reaches a log line. The art relay is a servlet of its own, so Spring MVC never sees the URL (it
 * would print the path, the query and the handler's arguments at DEBUG and TRACE), and the starter's request line logs
 * the path of a request and never its query, which is where the id is. This sends art requests through the whole app,
 * each kind of answer a service can give, with the root logger at TRACE, and reads everything that was logged. (The
 * loggers that {@code application.yaml} pins, such as Tomcat's {@code org.apache.coyote}, stay where it puts them: that
 * is the configuration the app runs with, and the app refuses to start with an access log.) Every request is read to
 * the end of its socket and a sentinel request closes the run, so no line can be written after the check. The
 * failure kinds, which need a scripted exchange, are in {@link ArtFailuresStayOutOfLogsTest}.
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
    private static final String SENTINEL = "/art/sonos/rooms/sentinel_probe";
    private static final FakeService SONOS = start();

    private LogCapture logs;

    @LocalServerPort
    private int port;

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
        logs = new LogCapture(Logger.ROOT_LOGGER_NAME, Level.TRACE);
    }

    @AfterEach
    void stopListening() {
        logs.close();
    }

    private void fence() throws IOException {
        Wire.send(port, "GET", SENTINEL + "?v=" + ID, "");
        LogLeaks.awaitSentinel(logs, SENTINEL);
    }

    private static boolean isRequestLine(ILoggingEvent event) {
        return event.getLoggerName().endsWith("ClientIdFilter");
    }

    @Test
    void noArtIdIsLoggedForAnyKindOfAnswerWithTheRootLoggerAtTrace() throws IOException {
        Wire.send(port, "GET", "/art/sonos/rooms/" + KEY + "?v=" + ID, "");
        Wire.send(port, "GET", "/art/sonos/rooms/" + KEY + "?v=" + OTHER_ID, "");
        Wire.send(port, "HEAD", "/art/sonos/rooms/" + KEY + "?v=" + ID, "");
        Wire.send(port, "GET", "/art/sonos/favourites/" + KEY + "?v=" + ID, "");
        Wire.send(port, "GET", "/art/sonos/favourites/missing?v=" + ID, "");
        Wire.send(port, "GET", "/art/sonos/rooms/Bad_Key?v=" + ID, "");
        Wire.send(port, "GET", "/art/sonos/rooms/" + KEY + "?v=" + ID + "&x=1", "");
        Wire.send(port, "POST", "/art/sonos/rooms/" + KEY + "?v=" + ID, "");
        // Answered 403 by the origin filter before the request line is written, so it has no line of its own.
        Wire.send(port, "GET", "/art/sonos/rooms/" + KEY + "?v=" + ID, "Origin: http://evil.example\r\n");
        fence();

        LogLeaks.assertNoneLogged(logs, ID, OTHER_ID);
        assertThat(logs.events()).filteredOn(ArtIdsStayOutOfLogsTest::isRequestLine).hasSizeGreaterThanOrEqualTo(9);
    }

    @Test
    void theRequestLineStillLogsThePathAndNeverTheQuery() throws IOException {
        Wire.send(port, "GET", "/art/sonos/rooms/" + KEY + "?v=" + ID, "");
        fence();

        assertThat(logs.events()).filteredOn(ArtIdsStayOutOfLogsTest::isRequestLine)
            .filteredOn(event -> event.getFormattedMessage().contains(KEY)).isNotEmpty().allSatisfy(event -> {
                assertThat(event.getFormattedMessage()).contains("/art/sonos/rooms/" + KEY).doesNotContain("?")
                    .doesNotContain(ID);
                assertThat(LogLeaks.textsOf(event)).noneMatch(text -> text.contains(ID));
            });
    }

    @Test
    void theArtServletIsTheOnlyThingMappedUnderArtSoMvcNeverSeesTheUrl() throws IOException {
        Wire.send(port, "GET", "/art/sonos/rooms/" + KEY + "?v=" + ID, "");
        fence();

        assertThat(logs.events()).extracting(ILoggingEvent::getLoggerName)
            .doesNotContain("org.springframework.web.servlet.DispatcherServlet");
    }

    @Test
    void theCheckWouldSeeAQueryThatSpringMvcLogsSoTheServletIsWhatKeepsTheIdOut() throws IOException {
        Wire.send(port, "GET", "/commands?client=query_probe", "");
        fence();

        assertThat(logs.events()).as("Spring MVC logs the query of a page it dispatches")
            .anyMatch(event -> LogLeaks.textsOf(event).stream().anyMatch(text -> text.contains("query_probe")));
    }
}
