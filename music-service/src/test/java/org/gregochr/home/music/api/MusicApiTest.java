package org.gregochr.home.music.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Matcher;

import org.gregochr.home.music.config.ManualTime;
import org.gregochr.home.music.config.MusicFiles;
import org.gregochr.home.music.apple.StubApple;
import org.gregochr.home.music.config.MusicServiceApplication;
import org.gregochr.home.music.library.LibraryKinds;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.SseFraming;
import org.gregochr.home.platform.web.sse.SseSessions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

/** The endpoints over the running service, with a list of two entries. */
@Tag("spring")
@SpringBootTest(classes = MusicServiceApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ManualTime.class)
class MusicApiTest {

    @Autowired
    private SseSessions sessions;

    private static final Path FILE = listFile();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("music.file", FILE::toString);
    }

    private static Path listFile() {
        try {
            Path file = Files.createTempFile("music", ".yaml");
            file.toFile().deleteOnExit();
            return Files.writeString(file, MusicFiles.GOOD);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ManualScheduler scheduler;

    @Autowired
    private DeviceReports reports;

    @Autowired
    private StubApple apple;

    @Autowired
    private Clock clock;

    @BeforeEach
    void read() {
        scheduler.advance(Duration.ofSeconds(6));
    }

    private String body(String path) throws Exception {
        return mvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static <T> T at(String body, String path) {
        return JsonPath.read(body, path);
    }

    @Test
    void stateHasTheListAndEveryEntry() throws Exception {
        String state = body("/v1/state");

        assertThat((String) at(state, "$.service")).isEqualTo("music");
        String home = "$.resources['library/home'].reported.";
        assertThat((String) at(state, home + "list")).isEqualTo("ok");
        assertThat((List<?>) at(state, home + "problems")).isEmpty();
        assertThat((Integer) at(state, home + "entries")).isEqualTo(2);
        assertThat((Boolean) at(state, home + "online")).isTrue();
        assertThat((String) at(state, "$.resources['entries/dinner'].reported.item.id"))
            .isEqualTo(MusicFiles.PLAYLIST);
    }

    @Test
    void anEntryHasItsNullMembersWritten() throws Exception {
        String entry = body("/v1/entries/calm");

        assertThat((String) at(entry, "$.reported.name")).isEqualTo("Calm");
        assertThat((String) at(entry, "$.reported.item.provider")).isEqualTo("global-player");
        assertThat((String) at(entry, "$.reported.item.type")).isEqualTo("station");
        assertThat((String) at(entry, "$.reported.item.id")).isEqualTo("global_svc_374");
        assertThat(entry).contains("\"shuffle\":null", "\"artist\":null", "\"art\":null", "\"desired\":null");
    }

    @Test
    void anUnknownOrInvalidEntryKeyIsUnknown() throws Exception {
        for (String key : new String[] {"nothing", "Not-A-Key"}) {
            MockHttpServletResponse response = mvc.perform(get("/v1/entries/" + key))
                .andExpect(status().isNotFound()).andReturn().getResponse();

            assertThat(response.getContentType()).isEqualTo("application/problem+json");
            assertThat((String) at(response.getContentAsString(), "$.type"))
                .isEqualTo("urn:home-control:problem:unknown-resource");
        }
    }

    @Test
    @DirtiesContext
    void anEntryThatLeftBetweenTheListAndTheStoreIsUnknown() throws Exception {
        // What a request sees when the store has the entry gone before the list it looked in has changed.
        reports.report(LibraryKinds.entry(ResourceKey.of("calm")), GoneState.of("0123456789abcdef"));

        mvc.perform(get("/v1/entries/calm")).andExpect(status().isNotFound());
    }

    @Test
    void theCatalogueHasTheEntriesAndTheProviders() throws Exception {
        String catalogue = body("/v1/catalogue");

        assertThat((List<?>) at(catalogue, "$.entries[*].key")).isEqualTo(List.of("calm", "dinner"));
        assertThat((Boolean) at(catalogue, "$.entries[1].shuffle")).isTrue();
        assertThat((String) at(catalogue, "$.providers[0].provider")).isEqualTo("apple-music");
        assertThat((List<?>) at(catalogue, "$.providers[0].search")).isEmpty();
        assertThat((String) at(catalogue, "$.providers[1].types[0]")).isEqualTo("station");
    }

    @Test
    void thereAreNoCommandsAndNoArt() throws Exception {
        assertThat((List<?>) at(body("/v1/commands"), "$.commands")).isEmpty();
        mvc.perform(post("/v1/entries/calm")).andExpect(status().isMethodNotAllowed());
        mvc.perform(get("/v1/entries/calm/art")).andExpect(status().isNotFound());
    }

    @Test
    void withoutACountrySearchIsUnavailableAndSaysWhichKeyIsMissing() throws Exception {
        for (String q : new String[] {"words", "https://music.apple.com/gb/album/x/1"}) {
            MockHttpServletResponse response = mvc.perform(get("/v1/search").header("X-Client-Id", "admin")
                    .param("provider", "apple-music").param("type", "album").param("q", q))
                .andExpect(status().isServiceUnavailable()).andReturn().getResponse();

            assertThat((String) at(response.getContentAsString(), "$.type"))
                .isEqualTo("urn:home-control:problem:source-unavailable");
            assertThat((String) at(response.getContentAsString(), "$.detail")).contains("music.country");
        }
        assertThat(apple.asked).isEmpty();
    }

    @Test
    void theEventStreamNeedsAClientId() throws Exception {
        mvc.perform(get("/v1/events")).andExpect(status().isBadRequest());
    }

    @Test
    void theStreamSendsTheServicesTimeBehindEachHeartbeat() throws Exception {
        MockHttpServletResponse response = mvc.perform(get("/v1/events").header("Accept", "text/event-stream")
            .header("X-Client-Id", "deck_adapter")).andReturn().getResponse();
        try {
            Supplier<String> text = () -> new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
            Eventually.await("the heartbeat", () -> SseFraming.HEARTBEAT.matcher(text.get()).find());
            Matcher heartbeat = SseFraming.HEARTBEAT.matcher(text.get());
            assertThat(heartbeat.find()).isTrue();
            // the service's clock stands still here, so the time said is exactly its own
            assertThat(Instant.parse(heartbeat.group(1))).isEqualTo(clock.instant().truncatedTo(ChronoUnit.MILLIS));
        } finally {
            sessions.closeAll(Duration.ofSeconds(5));
        }
    }

}
