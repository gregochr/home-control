package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.Health;
import org.gregochr.home.admin.read.HueState;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.SonosState;
import org.gregochr.home.admin.testing.Bodies;
import org.gregochr.home.admin.testing.FakeService;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The source against three stand-in services: what it asks each one, and that it asks them all at once. */
class HttpServiceSourceTest {


    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final FakeService sonos = start();
    private final FakeService hue = start();
    private final FakeService deck = start();

    private static FakeService start() {
        try {
            return new FakeService();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @AfterEach
    void stop() {
        sonos.close();
        hue.close();
        deck.close();
        executor.close();
    }

    private ServiceClient client(String name, URI base, Duration deadline) {
        return new ServiceClient(name, base, ServiceClient.httpClient(executor, TestPatience.SOCKET), deadline);
    }

    private HttpServiceSource source(boolean withDeck, Duration deadline) {
        return source(withDeck, deadline, deadline);
    }

    /** A source whose hue client has its own deadline and whose other clients have the other one. */
    private HttpServiceSource source(boolean withDeck, Duration deadline, Duration hueDeadline) {
        return new HttpServiceSource(client("sonos", sonos.base(), deadline),
            client("hue", hue.base(), hueDeadline),
            withDeck ? Optional.of(client("deck", deck.base(), deadline)) : Optional.empty(), executor);
    }

    private void scriptAllWell() {
        sonos.script(request -> request.path().equals("/v1/state") ? FakeService.json(200, Bodies.SONOS_STATE)
            : FakeService.json(200, Bodies.SONOS_CATALOGUE));
        hue.script(request -> request.path().equals("/v1/state") ? FakeService.json(200, Bodies.HUE_STATE)
            : FakeService.json(200, Bodies.HUE_CATALOGUE));
        deck.script(request -> FakeService.json(200, "{\"status\":\"UP\"}"));
    }

    @Test
    void everyReadAsksTheRightPathOfTheRightService() {
        scriptAllWell();

        DevicesReads reads = source(true, TestPatience.SOCKET).devices();

        assertThat(sonos.requests()).extracting(FakeService.Request::path)
            .containsExactlyInAnyOrder("/v1/state", "/v1/catalogue");
        assertThat(hue.requests()).extracting(FakeService.Request::path)
            .containsExactlyInAnyOrder("/v1/state", "/v1/catalogue");
        assertThat(deck.requests()).extracting(FakeService.Request::path).containsExactly("/actuator/health");
        assertThat(reads.sonosState()).isInstanceOf(Read.Got.class);
        assertThat(reads.sonosCatalogue()).isInstanceOf(Read.Got.class);
        assertThat(reads.hueState()).isInstanceOf(Read.Got.class);
        assertThat(reads.hueCatalogue()).isInstanceOf(Read.Got.class);
        assertThat(reads.deckConfigured()).isTrue();
        assertThat(reads.deck()).isEqualTo(new Read.Got<>(new Health("UP")));
    }

    @Test
    void theSonosStateIsReadBySonosReadersAndTheHueStateByHueReaders() {
        scriptAllWell();

        DevicesReads reads = source(true, TestPatience.SOCKET).devices();

        assertThat(((Read.Got<SonosState>) reads.sonosState()).value().rooms())
            .hasSize(4);
        assertThat(((Read.Got<HueState>) reads.hueState()).value().groups())
            .hasSize(3);
    }

    @Test
    void withNoDeckClientNothingIsAskedOfTheDeckAndTheCardIsHidden() {
        scriptAllWell();

        DevicesReads reads = source(false, TestPatience.SOCKET).devices();

        assertThat(deck.requests()).isEmpty();
        assertThat(reads.deckConfigured()).isFalse();
    }

    @Test
    void aServiceThatFailsCostsOnlyItsOwnReads() {
        scriptAllWell();
        sonos.script(request -> FakeService.json(500, "{}"));

        DevicesReads reads = source(true, TestPatience.SOCKET).devices();

        assertThat(reads.sonosState()).isEqualTo(new Read.Missing<>("status 500"));
        assertThat(reads.sonosCatalogue()).isEqualTo(new Read.Missing<>("status 500"));
        assertThat(reads.hueState()).isInstanceOf(Read.Got.class);
        assertThat(reads.deck()).isInstanceOf(Read.Got.class);
    }

    @Test
    void aDeckThatIsDownAnswersWithItsHealthBody() {
        scriptAllWell();
        deck.script(request -> FakeService.json(503, "{\"status\":\"DOWN\"}"));

        assertThat(source(true, TestPatience.SOCKET).devices().deck()).isEqualTo(new Read.Got<>(new Health("DOWN")));
    }

    @Test
    void theReadsAreAskedAtTheSameTimeNotOneAfterTheOther() throws InterruptedException {
        scriptAllWell();
        sonos.script(request -> sonos.hold());
        hue.script(request -> hue.hold());
        deck.script(request -> deck.hold());
        AtomicReference<DevicesReads> result = new AtomicReference<>();
        Thread page = Thread.ofVirtual().start(() -> result.set(source(true, TestPatience.SOCKET).devices()));

        // All five reads are held, each for as long as the deadline, so only a source that asks them all at once ever
        // has all five requests in before any answer.
        sonos.awaitRequests(2);
        hue.awaitRequests(2);
        deck.awaitRequests(1);
        sonos.close();
        hue.close();
        deck.close();
        page.join(TestPatience.NETWORK);

        assertThat(page.isAlive()).as("the page read finished once the five reads were released").isFalse();
        assertThat(result.get()).isNotNull();
    }

    /**
     * The deadline is the thing under test, so it is short; the hold lasts until the fake is closed, which is always
     * longer. No read that has to succeed goes through the short-deadline client: every hue read is held, and every
     * other client has the full patience.
     */
    @Test
    void aServiceWhoseReadsRunOutOfTimeCostsOnlyItsOwnReads() {
        scriptAllWell();
        hue.script(request -> hue.hold());

        DevicesReads reads = source(true, TestPatience.SOCKET, Duration.ofMillis(300)).devices();

        assertThat(reads.hueState()).isEqualTo(new Read.Missing<>(Read.TIMEOUT));
        assertThat(reads.hueCatalogue()).isEqualTo(new Read.Missing<>(Read.TIMEOUT));
        assertThat(reads.sonosState()).isInstanceOf(Read.Got.class);
        assertThat(reads.sonosCatalogue()).isInstanceOf(Read.Got.class);
        assertThat(reads.deck()).isInstanceOf(Read.Got.class);
    }
}
