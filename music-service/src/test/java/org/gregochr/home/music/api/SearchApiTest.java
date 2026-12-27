package org.gregochr.home.music.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.gregochr.home.music.apple.StubApple;
import org.gregochr.home.music.config.ManualTime;
import org.gregochr.home.music.config.MusicFiles;
import org.gregochr.home.music.config.MusicServiceApplication;
import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.jayway.jsonpath.JsonPath;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** Search and the artists over the running service, with {@code music.country} set and a stub for Apple. */
@Tag("spring")
@SpringBootTest(classes = MusicServiceApplication.class, properties = "music.country=GB")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ManualTime.class)
class SearchApiTest {

    private static final Path FILE = listFile();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("music.file", FILE::toString);
    }

    private static Path listFile() {
        try {
            Path file = Files.createTempFile("music", ".yaml");
            file.toFile().deleteOnExit();
            return Files.writeString(file, MusicFiles.GOOD
                + "  album: { name: Album, item: { provider: apple-music, type: album, id: 77 } }\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ManualScheduler scheduler;

    @Autowired
    private StubApple apple;

    private MockHttpServletRequestBuilder search(String type, String q) {
        return get("/v1/search").header("X-Client-Id", "admin").param("provider", "apple-music").param("type", type)
            .param("q", q);
    }

    private String ok(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private void problem(MockHttpServletRequestBuilder request, int status, String slug) throws Exception {
        MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(response.getContentType()).isEqualTo("application/problem+json");
        assertThat((String) JsonPath.read(response.getContentAsString(), "$.type"))
            .isEqualTo("urn:home-control:problem:" + slug);
    }

    private static <T> T at(String body, String path) {
        return JsonPath.read(body, path);
    }

    @Test
    void theListsAlbumGetsItsArtistWithoutChangingTheListsStatus() throws Exception {
        apple.answer(uri -> uri.getPath().equals("/lookup")
            ? StubApple.results(StubApple.album(77, "N", "Ann")) : StubApple.results());
        String home = JsonPath.parse(ok(get("/v1/state"))).read("$.resources['library/home']").toString();

        scheduler.advance(Duration.ofSeconds(6));
        scheduler.advance(Duration.ZERO);

        String state = ok(get("/v1/state"));
        assertThat((String) at(state, "$.resources['entries/album'].reported.artist")).isEqualTo("Ann");
        assertThat((String) at(ok(get("/v1/catalogue")), "$.entries[2].artist")).isEqualTo("Ann");
        assertThat((Object) at(state, "$.resources['entries/dinner'].reported.artist")).isNull();
        assertThat((String) at(state, "$.resources['library/home'].reported.list")).isEqualTo("ok");
        assertThat(home).isNotEmpty();
        assertThat(apple.asked).filteredOn(uri -> uri.getPath().equals("/lookup")).singleElement()
            .satisfies(uri -> assertThat(uri.getQuery()).isEqualTo("id=77&country=gb"));
    }

    @Test
    void theCatalogueSaysAlbumsAndTracksCanBeSearched() throws Exception {
        assertThat((List<?>) at(ok(get("/v1/catalogue")), "$.providers[0].search")).isEqualTo(
            List.of("album", "track"));
    }

    @Test
    void aSearchAnswersWithEachItemNameAndArtist() throws Exception {
        apple.answer(StubApple.results(StubApple.track(5, "Song", "Bea")));

        String body = ok(search("track", "  a song "));

        assertThat((String) at(body, "$.results[0].item.provider")).isEqualTo("apple-music");
        assertThat((String) at(body, "$.results[0].item.type")).isEqualTo("track");
        assertThat((String) at(body, "$.results[0].item.id")).isEqualTo("5");
        assertThat((String) at(body, "$.results[0].name")).isEqualTo("Song");
        assertThat((String) at(body, "$.results[0].artist")).isEqualTo("Bea");
        assertThat(apple.asked).anySatisfy(uri -> assertThat(uri.getRawQuery())
            .startsWith("term=a+song&country=gb&"));
    }

    @ParameterizedTest
    @CsvSource({
        "https://music.apple.com/gb/playlist/a-name-that-is-long-enough-to-take-the-link-well-over-one-hundred/pl.abc,"
            + "playlist,pl.abc",
        "https://music.apple.com/us/album/x/12?i=34,track,34"
    })
    void aShareLinkIsAnsweredWithItsItemAndNobodyIsAsked(String link, String type, String id) throws Exception {
        int before = apple.asked.size();

        String body = ok(search("album", link));

        assertThat((List<?>) at(body, "$.results")).hasSize(1);
        assertThat((String) at(body, "$.results[0].item.type")).isEqualTo(type);
        assertThat((String) at(body, "$.results[0].item.id")).isEqualTo(id);
        assertThat((Object) at(body, "$.results[0].name")).isNull();
        assertThat(apple.asked).hasSize(before);
    }

    @Test
    void aSearchNeedsAValidClientId() throws Exception {
        int before = apple.asked.size();
        problem(get("/v1/search").param("provider", "apple-music").param("type", "album").param("q", "x"), 400,
            "invalid-request");
        problem(get("/v1/search").header("X-Client-Id", "Not valid").param("provider", "apple-music")
            .param("type", "album").param("q", "x"), 400, "invalid-request");
        assertThat(apple.asked).hasSize(before);
    }

    @ParameterizedTest
    @CsvSource({"global-player,album", "nobody,album", "apple-music,playlist", "apple-music,station",
        "apple-music,song"})
    void onlyAppleAlbumsAndTracksAreSearched(String provider, String type) throws Exception {
        int before = apple.asked.size();
        problem(get("/v1/search").header("X-Client-Id", "admin").param("provider", provider).param("type", type)
            .param("q", "x"), 400, "invalid-request");
        assertThat(apple.asked).hasSize(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "a\tb", "a\u0001b"})
    void anEmptyTermOrOneWithAControlCharacterIsRefused(String q) throws Exception {
        problem(search("album", q), 400, "invalid-request");
    }

    @Test
    void aTermIsAtMostOneHundredCharactersCountedAsCharacters() throws Exception {
        apple.answer(StubApple.results());

        ok(search("album", "\ud83d\ude00".repeat(100)));

        problem(search("album", "a".repeat(101)), 400, "invalid-request");
    }

    @Test
    void appleNotAnsweringIsSourceUnavailableAndTouchesNothingElse() throws Exception {
        scheduler.advance(Duration.ofSeconds(6));
        String before = ok(get("/v1/catalogue"));
        apple.answer(new Exchange.TimedOut());

        problem(search("album", "nobody answers"), 503, "source-unavailable");

        assertThat(ok(get("/v1/catalogue"))).isEqualTo(before);
        assertThat((String) at(ok(get("/v1/state")), "$.resources['library/home'].reported.list")).isEqualTo("ok");
        assertThat((String) at(ok(get("/actuator/health")), "$.status")).isEqualTo("UP");
    }

    @Test
    void nothingAboveDebugHoldsTheWords() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> logged = new ListAppender<>();
        logged.start();
        root.addAppender(logged);
        try {
            apple.answer(new Exchange.TimedOut());
            problem(search("album", "zebracrossing"), 503, "source-unavailable");
            problem(search("playlist", "zebracrossing"), 400, "invalid-request");
        } finally {
            root.detachAppender(logged);
        }
        assertThat(logged.list).filteredOn(event -> event.getLevel().isGreaterOrEqual(Level.INFO)).isNotEmpty()
            .noneSatisfy(event -> assertThat(event.getFormattedMessage() + event.getKeyValuePairs())
                .contains("zebracrossing"));
    }

    @Test
    void tomcatDoesNotLogWhatItCannotRead(@Autowired org.springframework.core.env.Environment environment) {
        assertThat(environment.getProperty("logging.level.org.apache.tomcat.util.http.Parameters")).isEqualTo("warn");
        assertThat(environment.getProperty("logging.level.org.apache.coyote.http11.Http11Processor"))
            .isEqualTo("warn");
    }
}
