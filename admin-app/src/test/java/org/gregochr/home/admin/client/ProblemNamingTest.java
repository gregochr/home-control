package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import ch.qos.logback.classic.Level;
import org.gregochr.home.admin.read.MusicReader;
import org.gregochr.home.admin.read.MusicResult;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.testing.FakeService;
import org.gregochr.home.admin.testing.LogCapture;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** How a search's answer and its problems are read, and that nothing of it is logged. */
class ProblemNamingTest {

    private static final String RESULT = "{\"results\":[{\"item\":{\"provider\":\"apple-music\",\"type\":\"album\","
        + "\"id\":\"12\"},\"name\":\"An album\",\"artist\":\"Ann\"}]}";

    private static final String SEARCH = "/v1/search?provider=apple-music&type=album&q=secretterm";

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final FakeService music = start();

    private static FakeService start() {
        try {
            return new FakeService();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @AfterEach
    void stop() {
        music.close();
        executor.close();
    }

    private ServiceClient client(Duration deadline) {
        URI base = music.base();
        return new ServiceClient("music", base, ServiceClient.httpClient(executor, TestPatience.SOCKET), deadline);
    }

    private Read<List<MusicResult>> search(FakeService.Reply reply) {
        music.script(request -> reply);
        return client(TestPatience.SOCKET).getNamingProblems(SEARCH, "search").flatMap(MusicReader::search);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        503 | {"type":"urn:home-control:problem:busy","detail":"secretterm"} | problem busy
        503 | {"type":"urn:home-control:problem:source-unavailable"}         | problem source-unavailable
        400 | {"type":"urn:home-control:problem:invalid-request"}            | problem invalid-request
        503 | {"type":"urn:home-control:problem:Not Plain"}                  | status 503
        503 | {"type":"urn:home-control:problem:"}                           | status 503
        503 | {"type":"urn:other:busy"}                                      | status 503
        503 | {"type":7}                                                     | status 503
        500 | rubbish                                                        | status 500
        502 | []                                                             | status 502
        200 | rubbish                                                        | bad-json
        200 | {"results":7}                                                  | bad-json
        """)
    void aSearchThatFailsSaysWhichProblemAndLogsNoneOfIt(int status, String body, String why) {
        try (LogCapture logs = new LogCapture("org.gregochr", Level.TRACE)) {
            assertThat(search(FakeService.json(status, body))).isEqualTo(new Read.Missing<>(why));

            assertThat(logs.messages()).noneMatch(message -> message.contains("secretterm"));
        }
    }

    @Test
    void aGoodAnswerIsReadAndItsTermIsNotLogged() {
        try (LogCapture logs = new LogCapture("org.gregochr", Level.TRACE)) {
            assertThat(search(FakeService.json(200, RESULT))).isInstanceOf(Read.Got.class);

            assertThat(logs.messages()).noneMatch(message -> message.contains("secretterm"));
        }
    }

    @Test
    void aSlugOfMoreThanFortyCharactersIsNotTakenIntoTheReason() {
        assertThat(search(FakeService.json(503, "{\"type\":\"urn:home-control:problem:" + "a".repeat(41) + "\"}")))
            .isEqualTo(new Read.Missing<>("status 503"));
        assertThat(search(FakeService.json(503, "{\"type\":\"urn:home-control:problem:" + "a".repeat(40) + "\"}")))
            .isEqualTo(new Read.Missing<>("problem " + "a".repeat(40)));
    }

    @Test
    void theProblemPrefixIsThePlatformsOwn() {
        assertThat(ServiceClient.PROBLEM_PREFIX).isEqualTo(ProblemType.URI_PREFIX);
    }

    @Test
    void aSearchTooLargeToReadIsSaidToBeSo() {
        assertThat(search(FakeService.bodyOf(200, (int) ServiceClient.MAX_BODY_BYTES + 1)))
            .isEqualTo(new Read.Missing<>(Read.TOO_LARGE));
    }

    /**
     * The search's client has its own, longer deadline. Its answer is held until a later read by a client with a
     * short one has timed out, so a search bound by the short deadline would have timed out first.
     */
    @Test
    void aClientWithTheLongerDeadlineOutwaitsOneWithTheShorter() {
        CountDownLatch release = new CountDownLatch(1);
        music.script(request -> exchange -> {
            awaitLatch(release);
            FakeService.json(200, RESULT).answer(exchange);
        });
        ServiceClient patient = client(TestPatience.NETWORK);
        ServiceClient brief = client(Duration.ofMillis(500));
        CompletableFuture<Read<List<MusicResult>>> search = CompletableFuture.supplyAsync(
            () -> patient.getNamingProblems(SEARCH, "search").flatMap(MusicReader::search), executor);
        music.awaitRequests(1);

        assertThat(brief.get("/held", "held")).isEqualTo(new Read.Missing<>(Read.TIMEOUT));
        release.countDown();

        assertThat(search.join()).isInstanceOf(Read.Got.class);
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            latch.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
