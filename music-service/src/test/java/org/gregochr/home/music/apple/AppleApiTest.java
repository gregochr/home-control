package org.gregochr.home.music.apple;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.gregochr.home.music.provider.Found;
import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.http.FailureKind;
import org.gregochr.home.platform.core.media.MusicItem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

class AppleApiTest {

    private static final String SECRET = "private words";

    private final StubApple apple = new StubApple();
    private final AppleApi api = new AppleApi(apple, "gb");
    private final Logger logger = (Logger) LoggerFactory.getLogger(AppleApi.class);
    private final ListAppender<ILoggingEvent> logged = new ListAppender<>();

    AppleApiTest() {
        logged.start();
        logger.addAppender(logged);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(logged);
    }

    private static MusicItem item(MusicItem.Type type, String id) {
        return new MusicItem(MusicItem.Provider.APPLE_MUSIC, type, id);
    }

    @Test
    void aSearchGoesToTheCompiledInHostWithTheCountryAndTheWordsEncoded() throws Exception {
        api.search(MusicItem.Type.TRACK, "a&country=us #?/é");

        assertThat(apple.asked).containsExactly(URI.create("https://itunes.apple.com/search?"
            + "term=a%26country%3Dus+%23%3F%2F%C3%A9&country=gb&media=music&entity=song&limit=25"));
        assertThat(apple.limits).containsExactly(Duration.ofSeconds(5));
    }

    @Test
    void anAlbumSearchAsksForAlbums() throws Exception {
        api.search(MusicItem.Type.ALBUM, "x");

        assertThat(apple.asked.get(0).getQuery()).contains("entity=album");
    }

    @Test
    void albumsHaveTheirCollectionIdAndOnlyTheTypeAskedForIsKept() throws Exception {
        apple.answer(StubApple.results(StubApple.album(1, "One", "Ann"), StubApple.track(2, "Two", "Bob")));

        List<Found> albums = api.search(MusicItem.Type.ALBUM, "x");

        assertThat(albums).containsExactly(new Found(item(MusicItem.Type.ALBUM, "1"), "One", "Ann"));
        assertThat(api.search(MusicItem.Type.TRACK, "x"))
            .containsExactly(new Found(item(MusicItem.Type.TRACK, "2"), "Two", "Bob"));
    }

    @Test
    void whatCannotBeShownOrPlayedIsSkipped() throws Exception {
        apple.answer(StubApple.results(
            "{\"wrapperType\":\"artist\",\"artistId\":1}",
            "{\"wrapperType\":\"track\",\"kind\":\"music-video\",\"trackId\":2,\"trackName\":\"v\"}",
            "{\"wrapperType\":\"collection\",\"collectionId\":\"3\",\"collectionName\":\"text id\"}",
            "{\"wrapperType\":\"collection\",\"collectionId\":1.5,\"collectionName\":\"not whole\"}",
            "{\"wrapperType\":\"collection\",\"collectionId\":-4,\"collectionName\":\"negative\"}",
            "{\"wrapperType\":\"collection\",\"collectionId\":5,\"collectionName\":\" \"}",
            "{\"wrapperType\":\"collection\",\"collectionId\":6,\"collectionName\":{}}",
            "{\"wrapperType\":\"other\",\"kind\":\"song\",\"trackId\":9,\"trackName\":\"not a track\"}",
            "7", "null",
            StubApple.album(8, "Ei\\u202Eght $(x)", "")));

        assertThat(api.search(MusicItem.Type.ALBUM, "x"))
            .containsExactly(new Found(item(MusicItem.Type.ALBUM, "8"), "Eight x)", null));
        assertThat(api.search(MusicItem.Type.TRACK, "x")).isEmpty();
    }

    @Test
    void atMostTwentyFiveAreKept() throws Exception {
        apple.answer(StubApple.results(Stream.iterate(1, n -> n + 1).limit(30)
            .map(n -> StubApple.album(n, "a" + n, "b")).toArray(String[]::new)));

        assertThat(api.search(MusicItem.Type.ALBUM, "x")).hasSize(25);
    }

    @Test
    void aLookupAsksForAllTheIdsAtOnceAndMatchesByTheirKind() throws Exception {
        List<MusicItem> items = List.of(item(MusicItem.Type.ALBUM, "10"), item(MusicItem.Type.TRACK, "11"),
            item(MusicItem.Type.TRACK, "12"), item(MusicItem.Type.ALBUM, "13"));
        // 999999 is the album of each track: asked for by nobody, so not an answer.
        apple.answer(StubApple.results(StubApple.album(10, "A", "Ann"), StubApple.track(11, "T", "Bob"),
            StubApple.track(10, "same number, other kind", "Eve"), StubApple.album(13, "N", "")));

        Map<MusicItem, String> artists = api.lookup(items);

        assertThat(apple.asked).containsExactly(
            URI.create("https://itunes.apple.com/lookup?id=10,11,12,13&country=gb"));
        assertThat(artists).containsExactly(Map.entry(item(MusicItem.Type.ALBUM, "10"), "Ann"),
            Map.entry(item(MusicItem.Type.TRACK, "11"), "Bob"));
    }

    static Stream<Arguments> failures() {
        return Stream.of(
            Arguments.of(StubApple.body(403, "{\"results\":[]}"), "status-403"),
            Arguments.of(StubApple.body(429, ""), "status-429"),
            Arguments.of(StubApple.body(302, ""), "status-302"),
            Arguments.of(StubApple.body(500, "oops"), "status-500"),
            Arguments.of(StubApple.body(200, "<html>"), "bad-body"),
            Arguments.of(StubApple.body(200, ""), "bad-body"),
            Arguments.of(StubApple.body(200, "{\"results\":{}}"), "bad-body"),
            Arguments.of(StubApple.body(200, "[".repeat(100)), "bad-body"),
            Arguments.of(new Exchange.TooLarge(200, 1), "too-large"),
            Arguments.of(new Exchange.TimedOut(), "timed-out"),
            Arguments.of(new Exchange.Failed(FailureKind.NO_ROUTE, new IOException(SECRET), false), "unreachable"));
    }

    @ParameterizedTest
    @MethodSource("failures")
    void everyWayOfNotAnsweringIsOneFailureThatSaysNothingOfWhatWasAsked(Exchange exchange, String reason) {
        apple.answer(exchange);

        assertThatThrownBy(() -> api.search(MusicItem.Type.ALBUM, SECRET)).isInstanceOf(AppleFailure.class)
            .hasMessage(reason);
        assertThat(logged.list).extracting(ILoggingEvent::getFormattedMessage)
            .containsExactly("Apple is not answering reason=" + reason);
    }

    @Test
    void anExceptionFromTheClientIsAFailureToo() {
        apple.answer(uri -> {
            throw new IllegalStateException(uri.toString());
        });

        assertThatThrownBy(() -> api.search(MusicItem.Type.ALBUM, SECRET)).isInstanceOf(AppleFailure.class)
            .hasMessage("error").hasNoCause();
        assertThat(logged.list).filteredOn(event -> event.getLevel().isGreaterOrEqual(Level.INFO))
            .extracting(ILoggingEvent::getFormattedMessage).containsExactly("Apple is not answering reason=error");
        assertThat(logged.list).allSatisfy(event -> assertThat(event.getThrowableProxy()).isNull());
    }

    @Test
    void theLogSaysOnceThatAppleStoppedAnsweringAndOnceThatItDoesAgain() throws Exception {
        apple.answer(new Exchange.TimedOut());
        assertThatThrownBy(() -> api.search(MusicItem.Type.ALBUM, SECRET)).isInstanceOf(AppleFailure.class);
        assertThatThrownBy(() -> api.search(MusicItem.Type.ALBUM, SECRET)).isInstanceOf(AppleFailure.class);
        apple.answer(StubApple.results());
        api.search(MusicItem.Type.ALBUM, SECRET);
        api.search(MusicItem.Type.ALBUM, SECRET);

        assertThat(logged.list).extracting(ILoggingEvent::getFormattedMessage)
            .containsExactly("Apple is not answering reason=timed-out", "Apple is answering again");
        assertThat(logged.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.WARN, Level.INFO);
    }
}
