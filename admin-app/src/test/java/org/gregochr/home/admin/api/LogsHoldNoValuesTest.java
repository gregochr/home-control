package org.gregochr.home.admin.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import org.gregochr.home.admin.client.ServiceClient;
import org.gregochr.home.admin.config.AdminApplication;
import org.gregochr.home.admin.read.StateReader;
import org.gregochr.home.admin.testing.Bodies;
import org.gregochr.home.admin.testing.FakeService;
import org.gregochr.home.admin.testing.Reads;
import org.gregochr.home.admin.testing.StubSource;
import org.gregochr.home.admin.testing.StubSourceConfig;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The app logs no name, title, stream title, art id or tailnet identity, at any level it controls: what the
 * services send and what
 * a reader of the page is called never reach a log line, whether the page works or a read fails.
 */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(classes = AdminApplication.class)
@AutoConfigureMockMvc
@Import(StubSourceConfig.class)
class LogsHoldNoValuesTest {

    private static final String SECRET = "SECRET-VALUE-7f3a";
    private static final List<String> HEADERS = List.of("Tailscale-User-Login", "Tailscale-User-Name",
        "Tailscale-User-Profile-Pic", "X-Forwarded-For", "Referer", "Cookie");

    private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Logger appLogger = (Logger) LoggerFactory.getLogger("org.gregochr");
    private Level before;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private StubSource source;

    @BeforeEach
    void listen() {
        before = root.getLevel();
        // Spring prints a view's whole model at DEBUG (the app's yaml pins the view loggers to INFO, and
        // MockMvc's own servlet is test-only), so the framework is listened to at INFO and the app's own loggers at
        // every level.
        root.setLevel(Level.INFO);
        appLogger.setLevel(Level.TRACE);
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void stopListening() {
        root.detachAppender(appender);
        appender.stop();
        root.setLevel(before);
        appLogger.setLevel(null);
        source.reset();
    }

    private void assertNoSecretLogged() {
        assertThat(appender.list).as("something was logged, so the check can see").isNotEmpty();
        for (ILoggingEvent event : appender.list) {
            assertThat(event.getFormattedMessage()).as(event.getLoggerName()).doesNotContain(SECRET);
            assertThat(event.getMDCPropertyMap().values()).noneMatch(value -> value.contains(SECRET));
            for (IThrowableProxy proxy = event.getThrowableProxy(); proxy != null; proxy = proxy.getCause()) {
                assertThat(proxy.getMessage() == null ? "" : proxy.getMessage()).doesNotContain(SECRET);
            }
        }
    }

    @Test
    void aPageOfSecretNamesAndAReaderWithSecretHeadersLogsNeitherAtAnyLevel() throws Exception {
        String sonosState = "{\"resources\":{\"rooms/lounge\":{\"reported\":{\"online\":true,\"playback\":\"PLAYING\","
            + "\"source\":\"" + SECRET + "\",\"favourite\":\"radio_one\",\"streamTitle\":\"" + SECRET
            + "\",\"track\":{\"title\":\"" + SECRET + "\",\"artist\":\"" + SECRET + "\",\"art\":\"" + SECRET
            + "\"}}}}}";
        String sonosCatalogue = "{\"rooms\":[{\"key\":\"lounge\",\"name\":\"" + SECRET
            + "\"}],\"favourites\":[{\"key\":\"radio_one\",\"name\":\"" + SECRET + "\"}]}";
        source.set(Reads.of(sonosState, sonosCatalogue, "{\"resources\":{}}", "{}"));
        var request = get("/");
        HEADERS.forEach(header -> request.header(header, SECRET));

        mvc.perform(request).andReturn();
        mvc.perform(get("/static/admin.css")).andReturn();

        assertNoSecretLogged();
    }

    @Test
    void theDiscoveryPageLogsNoNameKindOrReasonItShows() throws Exception {
        String catalogue = "{\"rooms\":[{\"key\":\"lounge\",\"id\":\"0123456789abcdef\",\"name\":\"" + SECRET
            + "\",\"pinned\":true}],\"unresolved\":[{\"kind\":\"" + SECRET + "\",\"reason\":\"" + SECRET
            + "\"}]}";
        source.set(Reads.of("{\"resources\":{}}", catalogue, "{\"resources\":{}}", catalogue));
        var request = get("/discovery");
        HEADERS.forEach(header -> request.header(header, SECRET));

        mvc.perform(request).andReturn();

        assertNoSecretLogged();
    }

    @Test
    void theCataloguePageLogsNoNameTypeOrGroupItShows() throws Exception {
        String sonosCatalogue = "{\"favourites\":[{\"key\":\"radio_one\",\"name\":\"" + SECRET
            + "\",\"type\":\"" + SECRET + "\",\"playable\":true}]}";
        String hueCatalogue = "{\"scenes\":[{\"key\":\"lounge_relax\",\"name\":\"" + SECRET
            + "\",\"group\":\"" + SECRET + "\"}]}";
        source.set(Reads.of("{\"resources\":{}}", sonosCatalogue, "{\"resources\":{}}", hueCatalogue));
        var request = get("/catalogue");
        HEADERS.forEach(header -> request.header(header, SECRET));

        mvc.perform(request).andReturn();

        assertNoSecretLogged();
    }

    @Test
    void theMusicPageLogsNoTermNameOrIdItShows() throws Exception {
        source.setMusic(query -> Reads.music(query, Bodies.MUSIC_STATE, Bodies.MUSIC_CATALOGUE, Reads.search("""
            {"results":[{"item":{"provider":"apple-music","type":"album","id":"%1$s"},"name":"%1$s",
              "artist":"%1$s"}]}
            """.formatted(SECRET))));

        var request = get("/music").param("q", SECRET);
        mvc.perform(request).andReturn();
        mvc.perform(get("/music").param("q", SECRET).header("Sec-Fetch-Site", "cross-site")).andReturn();

        assertNoSecretLogged();
    }

    @Test
    void aFailedReadLogsNoPartOfTheBodyItGot() throws IOException {
        try (FakeService service = new FakeService();
                ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            ServiceClient client = new ServiceClient("sonos", service.base(),
                ServiceClient.httpClient(executor, TestPatience.SOCKET), TestPatience.SOCKET);
            service.script(request -> request.path().equals("/v1/state")
                ? FakeService.json(500, "{\"detail\":\"" + SECRET + "\"}")
                : FakeService.json(200, "{\"resources\": " + SECRET + "}"));

            client.get("/v1/state", "state");
            client.get("/v1/catalogue", "catalogue").flatMap(StateReader::sonos);
        }

        assertNoSecretLogged();
    }

    @Test
    void aCommandsPageOfSecretOutcomesLogsNoIdClientResourceOrProblemDetailAtAnyLevel() throws Exception {
        String id = "00000000-0000-4000-8000-0000000000a1";
        String text = "\"" + SECRET + "\"";
        String outcome = "{\"commandId\":\"" + id + "\",\"command\":" + text + ",\"status\":\"failed\","
            + "\"resource\":" + text + ",\"clientId\":" + text + ",\"problem\":{\"type\":" + text + ",\"detail\":"
            + text + ",\"reason\":" + text + ",\"failedStep\":" + text + "}}";
        source.setCommands(query -> Reads.commands(query,
            Reads.sonosCommands("{\"commands\":[" + outcome + "]}", "{\"resources\":{\"rooms/" + "lounge"
                + "\":{\"reported\":{},\"pendingCommandId\":" + text + "}}}"),
            Reads.hueCommands("{\"commands\":[]}", "{\"resources\":{}}"), Reads.outcome(outcome)));
        var request = get("/commands").param("service", "sonos").param("id", id);
        HEADERS.forEach(header -> request.header(header, SECRET));

        mvc.perform(request).andReturn();
        mvc.perform(get("/commands").param("client", SECRET)).andReturn();

        assertNoSecretLogged();
    }

    @Test
    void aFailedCommandsReadLogsNoPartOfTheBodyItGot() throws IOException {
        try (FakeService service = new FakeService();
                ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            ServiceClient client = new ServiceClient("hue", service.base(),
                ServiceClient.httpClient(executor, TestPatience.SOCKET), TestPatience.SOCKET);
            service.script(request -> request.path().equals("/v1/commands")
                ? FakeService.json(500, "{\"detail\":\"" + SECRET + "\"}")
                : FakeService.json(404, "{\"detail\":\"" + SECRET + "\",\"commandId\":\"" + SECRET + "\"}"));

            client.get("/v1/commands?limit=200&client=" + SECRET, "commands");
            client.get("/v1/commands/" + SECRET, "command");
        }

        assertNoSecretLogged();
    }
}
