package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.testing.ArtServer;
import org.gregochr.home.sonos.testing.ArtServer.Answer;
import org.gregochr.home.sonos.testing.Images;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The art client against a real HTTP server on 127.0.0.1: what it accepts, what it refuses, and what it never does. */
class ArtFetcherTest {

    private static final String PATH = "/getaa?s=1";
    private static final long CAP = 1024;

    private ArtServer server;
    private ArtFetcher fetcher;

    @BeforeEach
    void start() throws Exception {
        server = new ArtServer();
        fetcher = new ArtFetcher(Duration.ofSeconds(1), CAP);
    }

    @AfterEach
    void stop() {
        fetcher.close();
        server.close();
    }

    private URI url(String pathAndQuery) {
        return URI.create("http://127.0.0.1:" + server.port() + pathAndQuery);
    }

    private ArtResult fetch(String pathAndQuery) {
        return fetcher.fetch(url(pathAndQuery), Deadline.after(Ticker.system(), TestPatience.NETWORK));
    }

    @Test
    void aJpegWhoseHeaderAndBytesAgreeIsAccepted() {
        byte[] jpeg = Images.jpeg(300, 300);
        server.answer(PATH, Answer.ok("image/jpeg", jpeg));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Image(ImageType.JPEG, jpeg));
    }

    @Test
    void aJpegSentAsImageJpgIsAcceptedAndIsStillAJpeg() {
        byte[] jpeg = Images.jpeg(300, 300);
        server.answer(PATH, Answer.ok("IMAGE/JPG; charset=x", jpeg));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Image(ImageType.JPEG, jpeg));
    }

    @Test
    void aPngSentAsImageJpgIsRefusedAsContent() {
        server.answer(PATH, Answer.ok("image/jpg", Images.png(10, 10)));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT));
    }

    @Test
    void garbageSentAsImageJpgIsRefusedAsContent() {
        server.answer(PATH, Answer.ok("image/jpg", "<html>".getBytes(StandardCharsets.UTF_8)));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT));
    }

    @Test
    void aJpegSentAsImagePjpegIsStillRefusedAsContentType() {
        server.answer(PATH, Answer.ok("image/pjpeg", Images.jpeg(300, 300)));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT_TYPE));
    }

    @Test
    void aPngWithAParameterOnItsContentTypeIsAccepted() {
        byte[] png = Images.png(300, 300);
        server.answer(PATH, Answer.ok("image/png; charset=binary", png));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Image(ImageType.PNG, png));
    }

    @Test
    void aSystemProxyIsNeverUsed() {
        String[] names = {"http.proxyHost", "http.proxyPort", "http.nonProxyHosts"};
        String[] before = {System.getProperty(names[0]), System.getProperty(names[1]), System.getProperty(names[2])};
        System.setProperty(names[0], "127.0.0.1");
        System.setProperty(names[1], "9");
        System.setProperty(names[2], "");
        try (ArtFetcher direct = new ArtFetcher(Duration.ofSeconds(1), CAP)) {
            byte[] png = Images.png(10, 10);
            server.answer(PATH, Answer.ok("image/png", png));

            ArtResult result = direct.fetch(url(PATH), Deadline.after(Ticker.system(), TestPatience.NETWORK));

            assertThat(result).isEqualTo(new ArtResult.Image(ImageType.PNG, png));
            assertThat(server.requests()).containsExactly(PATH);
        } finally {
            for (int i = 0; i < names.length; i++) {
                if (before[i] == null) {
                    System.clearProperty(names[i]);
                } else {
                    System.setProperty(names[i], before[i]);
                }
            }
        }
    }

    @Test
    void aFetchMakesExactlyOneRequestForTheGivenPathAndQuery() {
        server.answer(PATH, Answer.ok("image/png", Images.png(10, 10)));

        fetch(PATH);

        assertThat(server.requests()).containsExactly(PATH);
    }

    @Test
    void aBodyOverTheCapIsRefusedAsTooLarge() {
        server.answer(PATH, Answer.ok("image/png", Images.png(300, 300, (int) CAP)));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Refused(ArtRefusal.TOO_LARGE));
    }

    @Test
    void aBodyExactlyAtTheCapIsAccepted() {
        byte[] atCap = Images.png(300, 300, (int) CAP - Images.png(300, 300).length);
        assertThat(atCap).hasSize((int) CAP);
        server.answer(PATH, Answer.ok("image/png", atCap));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Image(ImageType.PNG, atCap));
    }

    @Test
    void aContentTypeThatIsNotAnImageIsRefused() {
        server.answer(PATH, Answer.ok("text/html", Images.png(10, 10)));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT_TYPE));
    }

    @Test
    void anSvgIsRefusedWhateverItsBytes() {
        server.answer(PATH, Answer.ok("image/svg+xml", "<svg/>".getBytes(StandardCharsets.UTF_8)));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT_TYPE));
    }

    @Test
    void noContentTypeIsRefused() {
        server.answer(PATH, new Answer(200, null, Images.png(10, 10), Map.of()));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT_TYPE));
    }

    @Test
    void aJpegHeaderOverPngBytesIsRefusedAsContent() {
        server.answer(PATH, Answer.ok("image/jpeg", Images.png(10, 10)));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT));
    }

    @Test
    void bytesThatAreNotAnImageAreRefusedAsContent() {
        server.answer(PATH, Answer.ok("image/png", "<html>".getBytes(StandardCharsets.UTF_8)));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT));
    }

    @Test
    void anImageOverTheDimensionLimitIsRefusedAsDimensions() {
        server.answer(PATH, Answer.ok("image/png", Images.png(4001, 10)));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Refused(ArtRefusal.DIMENSIONS));
    }

    @Test
    void aSideOfTwoToThe31OrMoreIsRefusedAsDimensionsNotAsContent() {
        server.answer(PATH, Answer.ok("image/png", Images.png(Integer.MIN_VALUE, 10)));
        server.answer("/getaa?s=2", Answer.ok("image/png", Images.png(10, -1)));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Refused(ArtRefusal.DIMENSIONS));
        assertThat(fetch("/getaa?s=2")).isEqualTo(new ArtResult.Refused(ArtRefusal.DIMENSIONS));
    }

    @Test
    void aWebpIsRefusedWhateverItsBytes() {
        server.answer(PATH, Answer.ok("image/webp", Images.png(10, 10)));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Refused(ArtRefusal.CONTENT_TYPE));
    }

    @Test
    void anImageAtTheDimensionLimitIsAccepted() {
        byte[] png = Images.png(4000, 3000);
        server.answer(PATH, Answer.ok("image/png", png));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.Image(ImageType.PNG, png));
    }

    @Test
    void aRedirectIsNeverFollowedAndIsRefused() throws Exception {
        try (ArtServer elsewhere = new ArtServer()) {
            elsewhere.answer("/secret", Answer.ok("image/png", Images.png(10, 10)));
            server.answer(PATH, Answer.redirect(302, "http://127.0.0.1:" + elsewhere.port() + "/secret"));

            assertThat(fetch(PATH)).isEqualTo(new ArtResult.Refused(ArtRefusal.REDIRECT));
            assertThat(elsewhere.requests()).isEmpty();
        }
    }

    @Test
    void everyRedirectStatusIsRefusedAndNeverFollowed() throws Exception {
        try (ArtServer elsewhere = new ArtServer()) {
            for (int status : new int[] {300, 301, 303, 307, 308, 399}) {
                server.answer(PATH, Answer.redirect(status, "http://127.0.0.1:" + elsewhere.port() + "/x"));

                assertThat(fetch(PATH)).as("status %d", status).isEqualTo(new ArtResult.Refused(ArtRefusal.REDIRECT));
            }
            assertThat(elsewhere.requests()).isEmpty();
        }
    }

    @Test
    void aNotFoundMeansTheSpeakerHasNoSuchArt() {
        assertThat(fetch(PATH)).isEqualTo(new ArtResult.NotFound());
    }

    @Test
    void aGoneStatusAlsoMeansTheSpeakerHasNoSuchArt() {
        server.answer(PATH, Answer.status(410));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.NotFound());
    }

    @ParameterizedTest
    @ValueSource(ints = {203, 204, 206, 400, 401, 403, 408, 429, 499, 500, 503, 599})
    void everyOtherStatusThatIsNotA200IsTheSpeakersError(int status) {
        server.answer(PATH, Answer.status(status));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.SpeakerError());
    }

    @Test
    void aServerErrorIsTheSpeakersError() {
        server.answer(PATH, Answer.status(500));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.SpeakerError());
    }

    @Test
    void anOversizedErrorBodyIsStillJudgedByItsStatus() {
        server.answer(PATH, new Answer(500, "text/plain", new byte[(int) CAP + 1], Map.of()));

        assertThat(fetch(PATH)).isEqualTo(new ArtResult.SpeakerError());
    }

    @Test
    void aRefusedConnectionIsTheSpeakersError() {
        int port = server.port();
        server.close();

        assertThat(fetcher.fetch(URI.create("http://127.0.0.1:" + port + PATH),
            Deadline.after(Ticker.system(), TestPatience.NETWORK))).isEqualTo(new ArtResult.SpeakerError());
    }

    @Test
    void aDeadlineThatHasPassedTimesOutAndSendsNothing() {
        ManualTicker ticker = new ManualTicker();
        Deadline passed = Deadline.after(ticker, Duration.ofMillis(1));
        ticker.advance(Duration.ofSeconds(1));

        assertThat(fetcher.fetch(url(PATH), passed)).isEqualTo(new ArtResult.TimedOut());
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void aSpeakerThatNeverAnswersTimesOutAtTheDeadline() throws Exception {
        server.hold();
        server.answer(PATH, Answer.ok("image/png", Images.png(10, 10)));

        // The server holds every answer until the test ends, so a timeout is the only way this can come out.
        assertThat(fetcher.fetch(url(PATH), Deadline.after(Ticker.system(), Duration.ofMillis(200))))
            .isEqualTo(new ArtResult.TimedOut());
    }

    @Test
    void aBodyThatTricklesTimesOutAtTheDeadlineToo() throws Exception {
        server.answer(PATH, Answer.ok("image/png", Images.png(10, 10)));
        server.stallBody(PATH);

        assertThat(fetcher.fetch(url(PATH), Deadline.after(Ticker.system(), Duration.ofMillis(200))))
            .isEqualTo(new ArtResult.TimedOut());
        // The headers and the first byte were sent before the deadline, so it was the body that ran out of time.
        assertThat(server.bodyStarted()).isTrue();
    }

    @Test
    void anInterruptedFetchIsInterruptedNotATimeoutAndKeepsTheInterruptFlag() throws Exception {
        server.hold();
        server.answer(PATH, Answer.ok("image/png", Images.png(10, 10)));
        ArtResult[] result = new ArtResult[1];
        boolean[] interrupted = new boolean[1];
        Thread caller = new Thread(() -> {
            result[0] = fetcher.fetch(url(PATH), Deadline.after(Ticker.system(), TestPatience.NETWORK));
            interrupted[0] = Thread.currentThread().isInterrupted();
        });
        caller.start();
        server.awaitRequest();

        caller.interrupt();
        caller.join(TestPatience.PATIENCE);

        assertThat(caller.isAlive()).isFalse();
        assertThat(result[0]).isEqualTo(new ArtResult.Interrupted());
        assertThat(interrupted[0]).isTrue();
    }
}
