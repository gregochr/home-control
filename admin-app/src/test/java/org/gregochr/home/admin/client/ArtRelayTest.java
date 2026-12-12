package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.admin.client.ArtRelay.Answer;
import org.gregochr.home.admin.testing.FakeService;
import org.gregochr.home.admin.testing.Pictures;
import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The art relay against a stand-in for sonos-service on loopback: what it asks for, every check it makes on the way in
 * and on the answer, the slots, and the memory of a timeout. The deadline is short only where the deadline is what is
 * tested, and then it expires because the stand-in holds its answer; every other test is judged by its result.
 */
class ArtRelayTest {

    private static final String VERSION = "0f1e2d3c4b5a6978";
    private static final String OTHER_VERSION = "fedcba9876543210";
    private static final String ROOM = "/sonos/rooms/lounge";
    private static final String QUERY = "v=" + VERSION;
    private static final Duration SHORT = Duration.ofMillis(300);

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ManualTicker ticker = new ManualTicker();
    private final FakeService service = start();

    private static FakeService start() {
        try {
            return new FakeService();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @AfterEach
    void stop() {
        service.close();
        executor.close();
    }

    private ArtRelay relay(Duration deadline) {
        return relay(service.base(), deadline);
    }

    private ArtRelay relay(URI base, Duration deadline) {
        return new ArtRelay(base, ServiceClient.httpClient(executor, TestPatience.SOCKET), deadline,
            ArtRelay.SLOT_WAIT, ticker);
    }

    private ArtRelay relay() {
        return relay(TestPatience.SOCKET);
    }

    private static FakeService.Reply image(String contentType, String etag, byte[] body) {
        return FakeService.bytes(200, etag == null ? Map.of("Content-Type", contentType)
            : Map.of("Content-Type", contentType, "ETag", etag), body);
    }

    private static String tag(String version) {
        return "\"" + version + "\"";
    }

    private static Answer.Image imageOf(Answer answer) {
        assertThat(answer).isInstanceOf(Answer.Image.class);
        return (Answer.Image) answer;
    }

    @Test
    void aJpegIsRelayedAndMayBeKeptWhenTheTagIsTheIdAskedFor() {
        service.script(request -> image("image/jpeg", tag(VERSION), Pictures.jpeg()));

        Answer.Image answer = imageOf(relay().relay(ROOM, QUERY));

        assertThat(answer.type()).isEqualTo(ImageType.JPEG);
        assertThat(answer.bytes()).isEqualTo(Pictures.jpeg());
        assertThat(answer.size()).isEqualTo(Pictures.jpeg().length);
        assertThat(answer.immutable()).isTrue();
    }

    @Test
    void aPngIsRelayedAndMayBeKeptWhenTheTagIsTheIdAskedFor() {
        service.script(request -> image("image/png", tag(VERSION), Pictures.png()));

        Answer.Image answer = imageOf(relay().relay("/sonos/favourites/radio_one", QUERY));

        assertThat(answer.type()).isEqualTo(ImageType.PNG);
        assertThat(answer.bytes()).isEqualTo(Pictures.png());
        assertThat(answer.immutable()).isTrue();
    }

    @Test
    void aContentTypeWithParametersAndOddCaseIsStillTheType() {
        service.script(request -> image("Image/JPEG; charset=binary", tag(VERSION), Pictures.jpeg()));

        assertThat(imageOf(relay().relay(ROOM, QUERY)).type()).isEqualTo(ImageType.JPEG);
    }

    @Test
    void aTagForAnotherIdIsServedButNeverKept() {
        service.script(request -> image("image/jpeg", tag(OTHER_VERSION), Pictures.jpeg()));

        Answer.Image answer = imageOf(relay().relay(ROOM, QUERY));

        assertThat(answer.bytes()).isEqualTo(Pictures.jpeg());
        assertThat(answer.immutable()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0f1e2d3c4b5a6978", "W/\"0f1e2d3c4b5a6978\"", "\"0f1e2d3c4b5a6978", "\"0F1E2D3C4B5A6978\"",
        "\"0f1e2d3c4b5a69789\""})
    void aTagThatIsNotExactlyTheQuotedIdIsNotTheId(String etag) {
        service.script(request -> image("image/jpeg", etag, Pictures.jpeg()));

        assertThat(imageOf(relay().relay(ROOM, QUERY)).immutable()).isFalse();
    }

    @Test
    void noTagAtAllIsNeverKept() {
        service.script(request -> image("image/jpeg", null, Pictures.jpeg()));

        assertThat(imageOf(relay().relay(ROOM, QUERY)).immutable()).isFalse();
    }

    @Test
    void theRequestToTheServiceIsAGetOfTheArtWithTheAppsClientIdAndNothingElseOfTheBrowsers() {
        service.script(request -> image("image/jpeg", tag(VERSION), Pictures.jpeg()));
        ArtRelay relay = relay();

        relay.relay(ROOM, QUERY);
        relay.relay("/sonos/favourites/radio_one", "v=" + OTHER_VERSION);

        List<FakeService.Request> requests = service.requests();
        assertThat(requests).extracting(FakeService.Request::method).containsExactly("GET", "GET");
        assertThat(requests).extracting(FakeService.Request::path).containsExactly("/v1/rooms/lounge/art",
            "/v1/favourites/radio_one/art");
        assertThat(requests).extracting(FakeService.Request::query).containsExactly("", "");
        assertThat(requests).allSatisfy(request -> {
            assertThat(request.headers()).containsEntry("x-client-id", "admin")
                .containsEntry("accept", "image/jpeg, image/png").doesNotContainKeys("origin", "if-none-match",
                    "cookie", "referer");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/html", "text/html; charset=utf-8", "image/gif", "image/webp", "image/svg+xml",
        "application/octet-stream", "image/jpg", ""})
    void aJpegUnderAnotherContentTypeIsRefused(String contentType) {
        service.script(request -> image(contentType, tag(VERSION), Pictures.jpeg()));

        assertThat(relay().relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());
    }

    @Test
    void anAnswerWithNoContentTypeIsRefused() {
        service.script(request -> FakeService.bytes(200, Map.of("ETag", tag(VERSION)), Pictures.jpeg()));

        assertThat(relay().relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());
    }

    @Test
    void aHeaderThatSaysPngOverJpegBytesIsRefused() {
        service.script(request -> image("image/png", tag(VERSION), Pictures.jpeg()));

        assertThat(relay().relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());
    }

    @Test
    void aHeaderThatSaysJpegOverPngBytesIsRefused() {
        service.script(request -> image("image/jpeg", tag(VERSION), Pictures.png()));

        assertThat(relay().relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());
    }

    @Test
    void bytesThatAreNoImageAreRefusedWhateverTheHeaderSays() {
        service.script(request -> image("image/jpeg", tag(VERSION), "<html>not an image</html>".getBytes()));

        assertThat(relay().relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());
    }

    @Test
    void anEmptyBodyIsRefused() {
        service.script(request -> image("image/jpeg", tag(VERSION), new byte[0]));

        assertThat(relay().relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());
    }

    @Test
    void aPngThatClaimsTooManyPixelsIsRefused() {
        service.script(request -> image("image/png", tag(VERSION), Pictures.pngClaiming(5_000, 5_000)));

        assertThat(relay().relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());
    }

    @Test
    void aPngAtTheLargestSideTheLimitsAllowIsRelayed() {
        service.script(request -> image("image/png", tag(VERSION), Pictures.pngClaiming(3_000, 3_000)));

        assertThat(imageOf(relay().relay(ROOM, QUERY)).type()).isEqualTo(ImageType.PNG);
    }

    @Test
    void aBodyOfExactlyTheCapIsRelayed() {
        service.script(request -> image("image/jpeg", tag(VERSION),
            Pictures.jpegOfSize((int) ArtRelay.MAX_BODY_BYTES)));

        assertThat(imageOf(relay().relay(ROOM, QUERY)).size()).isEqualTo((int) ArtRelay.MAX_BODY_BYTES);
    }

    @Test
    void aBodyOneByteOverTheCapIsRefusedAndAskedAgainNextTime() {
        service.script(request -> image("image/jpeg", tag(VERSION),
            Pictures.jpegOfSize((int) ArtRelay.MAX_BODY_BYTES + 1)));
        ArtRelay relay = relay();

        assertThat(relay.relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());
        assertThat(relay.relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());

        assertThat(service.requests()).as("a refusal is not remembered, only a timeout is").hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(ints = {204, 301, 302, 304, 400, 404, 406, 500, 502, 503, 504})
    void anyStatusButOkIsRefusedEvenWithAGoodImage(int status) {
        service.script(request -> FakeService.bytes(status, Map.of("Content-Type", "image/jpeg", "ETag",
            tag(VERSION)), status == 204 || status == 304 ? new byte[0] : Pictures.jpeg()));

        assertThat(relay().relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());
    }

    @Test
    void aServiceThatCannotBeReachedIsRefused() throws IOException {
        URI closed;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closed = URI.create("http://127.0.0.1:" + socket.getLocalPort());
        }

        assertThat(relay(closed, TestPatience.SOCKET).relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());
    }

    @Test
    void aTimeoutIsRefusedAndTheSameRequestIsNotMadeAgainForTenSeconds() {
        service.script(request -> service.hold());
        ArtRelay relay = relay(SHORT);

        assertThat(relay.relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());
        service.awaitRequests(1);
        assertThat(relay.relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());

        assertThat(service.requests()).as("the second request made no call").hasSize(1);
    }

    @Test
    void theMemoryOfATimeoutIsForThatPathAndThatIdOnly() {
        service.script(request -> service.hold());
        ArtRelay relay = relay(SHORT);
        relay.relay(ROOM, QUERY);

        relay.relay(ROOM, "v=" + OTHER_VERSION);
        relay.relay("/sonos/favourites/lounge", QUERY);
        relay.relay("/sonos/rooms/bed1", QUERY);
        service.awaitRequests(4);

        assertThat(service.requests()).extracting(FakeService.Request::path).containsExactly(
            "/v1/rooms/lounge/art", "/v1/rooms/lounge/art", "/v1/favourites/lounge/art", "/v1/rooms/bed1/art");
    }

    @Test
    void aTimeoutIsRememberedForExactlyTenSeconds() {
        service.script(request -> service.hold());
        ArtRelay relay = relay(SHORT);
        relay.relay(ROOM, QUERY);
        service.awaitRequests(1);

        ticker.advance(ArtRelay.TIMEOUT_MEMORY.minusNanos(1));
        relay.relay(ROOM, QUERY);
        assertThat(service.requests()).as("one nanosecond short of ten seconds").hasSize(1);

        ticker.advance(Duration.ofNanos(1));
        relay.relay(ROOM, QUERY);
        service.awaitRequests(2);
        assertThat(service.requests()).as("ten seconds on").hasSize(2);
    }

    @Test
    void aFailureThatIsNotATimeoutIsNotRemembered() {
        service.script(request -> FakeService.status(503));
        ArtRelay relay = relay();

        relay.relay(ROOM, QUERY);
        relay.relay(ROOM, QUERY);

        assertThat(service.requests()).hasSize(2);
    }

    @Test
    void theMemoryOfTimeoutsIsBoundedAndDropsWhatHasExpiredToMakeRoom() {
        service.script(request -> service.hold());
        int room = 2;
        ArtRelay relay = new ArtRelay(service.base(), ServiceClient.httpClient(executor, TestPatience.SOCKET), SHORT,
            ArtRelay.SLOT_WAIT, ticker, room);
        relay.relay(ROOM, "v=%016x".formatted(1));
        relay.relay(ROOM, "v=%016x".formatted(2));
        service.awaitRequests(2);

        relay.relay(ROOM, "v=%016x".formatted(1));
        assertThat(service.requests()).as("a remembered timeout makes no call").hasSize(2);
        relay.relay(ROOM, "v=%016x".formatted(3));
        service.awaitRequests(3);
        relay.relay(ROOM, "v=%016x".formatted(3));
        service.awaitRequests(4);
        assertThat(service.requests()).as("a full memory takes no more, so the request is made each time").hasSize(4);

        ticker.advance(ArtRelay.TIMEOUT_MEMORY);
        relay.relay(ROOM, "v=%016x".formatted(3));
        service.awaitRequests(5);
        relay.relay(ROOM, "v=%016x".formatted(3));
        assertThat(service.requests()).as("what expired is dropped to make room, so the timeout is remembered")
            .hasSize(5);
    }

    @Test
    void theAppsLimitsAreTheOnesThePlanNames() {
        assertThat(ArtRelay.MEMORY_MAX).isEqualTo(256);
        assertThat(ArtRelay.TIMEOUT_MEMORY).isEqualTo(Duration.ofSeconds(10));
        assertThat(ArtRelay.DEADLINE).isEqualTo(Duration.ofSeconds(4));
        assertThat(ArtRelay.SLOT_WAIT).isEqualTo(Duration.ofMillis(500));
        assertThat(ArtRelay.SLOTS).isEqualTo(4);
        assertThat(ArtRelay.MAX_BODY_BYTES).isEqualTo(1024L * 1024);
    }

    @Test
    void fourRelaysRunAtOnceAndAFifthIsRefusedAfterTheSlotWaitWithNoCall() {
        service.script(request -> service.hold());
        ArtRelay relay = relay();
        List<CompletableFuture<Answer>> held = new ArrayList<>();
        for (int n = 0; n < ArtRelay.SLOTS; n++) {
            String query = "v=%016x".formatted(n);
            held.add(CompletableFuture.supplyAsync(() -> relay.relay(ROOM, query), executor));
        }
        service.awaitRequests(ArtRelay.SLOTS);

        Answer fifth = relay.relay(ROOM, "v=" + OTHER_VERSION);

        assertThat(fifth).isEqualTo(new Answer.NotFound());
        assertThat(service.requests()).as("the fifth made no call").hasSize(ArtRelay.SLOTS);
        service.close();
        held.forEach(future -> assertThat(future.join()).isEqualTo(new Answer.NotFound()));
    }

    @Test
    void aSlotIsGivenBackAfterEveryRelayWhateverItCameTo() {
        service.script(request -> FakeService.status(404));
        ArtRelay relay = relay();

        for (int n = 0; n < ArtRelay.SLOTS * 3; n++) {
            relay.relay(ROOM, QUERY);
        }

        assertThat(service.requests()).hasSize(ArtRelay.SLOTS * 3);
    }

    @Test
    void aSlotIsGivenBackAfterATimeoutToo() {
        service.script(request -> service.hold());
        ArtRelay relay = relay(SHORT);

        for (int n = 0; n < ArtRelay.SLOTS + 1; n++) {
            relay.relay(ROOM, "v=%016x".formatted(n));
        }
        service.awaitRequests(ArtRelay.SLOTS + 1);

        assertThat(service.requests()).hasSize(ArtRelay.SLOTS + 1);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "/", "/sonos", "/sonos/", "/sonos/rooms", "/sonos/rooms/", "/sonos/rooms/lounge/",
        "/sonos/rooms/lounge/art", "/sonos/zones/lounge", "/hue/rooms/lounge", "/Sonos/rooms/lounge",
        "/sonos/rooms/Lounge", "/sonos/rooms/1lounge", "/sonos/rooms/_lounge", "/sonos/rooms/lounge room",
        "/sonos/rooms/lounge%2Fx", "/sonos/rooms/..", "/sonos/rooms/../favourites/x", "/sonos/rooms/lounge;x=1",
        "/sonos/rooms/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "sonos/rooms/lounge", "//sonos/rooms/lounge",
        "/sonos/rooms/lounge\n", "/sonos/rooms/lounge?v=0f1e2d3c4b5a6978"})
    void aPathThatIsNotOneOfTheTwoIsRefusedWithNoCall(String path) {
        service.script(request -> image("image/jpeg", tag(VERSION), Pictures.jpeg()));

        assertThat(relay().relay(path, QUERY)).isEqualTo(new Answer.NotFound());
        assertThat(service.requests()).isEmpty();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "v", "v=", "v=0f1e2d3c4b5a697", "v=0f1e2d3c4b5a69788", "v=0F1E2D3C4B5A6978",
        "v=0f1e2d3c4b5a697g", "V=0f1e2d3c4b5a6978", "w=0f1e2d3c4b5a6978", "v=0f1e2d3c4b5a6978&x=1",
        "x=1&v=0f1e2d3c4b5a6978", "v=0f1e2d3c4b5a6978&v=0f1e2d3c4b5a6978", "v=0f1e2d3c4b5a6978&", "&v=0f1e2d3c4b5a6978",
        "?v=0f1e2d3c4b5a6978", "v=0f1e2d3c4b5a6978\n", " v=0f1e2d3c4b5a6978", "v=0f1e2d3c4b5a6978 ",
        "v=%30f1e2d3c4b5a6978", "v=0f1e2d3c4b5a6978;x=1", "v=..%2f..%2fetc"})
    void aQueryThatIsNotExactlyOneIdIsRefusedWithNoCall(String query) {
        service.script(request -> image("image/jpeg", tag(VERSION), Pictures.jpeg()));

        assertThat(relay().relay(ROOM, query)).isEqualTo(new Answer.NotFound());
        assertThat(service.requests()).isEmpty();
    }

    @Test
    void aThreadThatIsInterruptedGetsNothingMakesNoCallAndStaysInterrupted() {
        service.script(request -> image("image/jpeg", tag(VERSION), Pictures.jpeg()));
        ArtRelay relay = relay();

        Thread.currentThread().interrupt();
        Answer answer = relay.relay(ROOM, QUERY);
        boolean stillInterrupted = Thread.interrupted();

        assertThat(answer).isEqualTo(new Answer.NotFound());
        assertThat(stillInterrupted).isTrue();
        assertThat(service.requests()).isEmpty();
    }

    @Test
    void aRelayInterruptedWhileItWaitsForTheServiceGetsNothingAndStaysInterrupted() {
        service.script(request -> service.hold());
        ArtRelay relay = relay();
        AtomicBoolean stillInterrupted = new AtomicBoolean();
        CompletableFuture<Answer> waiting = new CompletableFuture<>();
        Thread thread = Thread.ofVirtual().start(() -> {
            Answer answer = relay.relay(ROOM, QUERY);
            stillInterrupted.set(Thread.currentThread().isInterrupted());
            waiting.complete(answer);
        });
        service.awaitRequests(1);

        thread.interrupt();
        Eventually.await("the relay to give up", waiting::isDone);

        assertThat(waiting.join()).isEqualTo(new Answer.NotFound());
        assertThat(stillInterrupted).isTrue();
    }

    @Test
    void anImageHasValueEqualityAndNeverShowsItsBytes() {
        Answer.Image first = new Answer.Image(ImageType.JPEG, new byte[] {1, 2}, true);
        Answer.Image same = new Answer.Image(ImageType.JPEG, new byte[] {1, 2}, true);
        byte[] mutable = {1, 2};
        Answer.Image copied = new Answer.Image(ImageType.JPEG, mutable, true);
        mutable[0] = 9;
        copied.bytes()[1] = 9;

        assertThat(first).isEqualTo(same).hasSameHashCodeAs(same)
            .isNotEqualTo(new Answer.Image(ImageType.PNG, new byte[] {1, 2}, true))
            .isNotEqualTo(new Answer.Image(ImageType.JPEG, new byte[] {1, 3}, true))
            .isNotEqualTo(new Answer.Image(ImageType.JPEG, new byte[] {1, 2}, false)).isNotEqualTo("x");
        assertThat(copied.bytes()).as("the bytes are copied in and out").containsExactly(1, 2);
        assertThat(first.toString()).isEqualTo("Image[type=JPEG, bytes=2, immutable=true]");
    }
}
