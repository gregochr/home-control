package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.Health;
import org.gregochr.home.admin.read.HueState;
import org.gregochr.home.admin.read.HueStatus;
import org.gregochr.home.admin.read.Outcome;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.SonosState;
import org.gregochr.home.admin.read.SonosStatus;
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
            withDeck ? Optional.of(client("deck", deck.base(), deadline)) : Optional.empty(), Optional.empty(),
            executor);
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

    private static final String COMMAND_ID = "00000000-0000-4000-8000-0000000000a1";

    private static FakeService.Reply healthy() {
        return FakeService.json(200, "{\"status\":\"UP\"}");
    }

    private void scriptCommands() {
        sonos.script(request -> switch (request.path()) {
            case "/v1/state" -> FakeService.json(200, Bodies.SONOS_STATE_WITH_STATUS);
            case "/v1/commands" -> FakeService.json(200, Bodies.SONOS_COMMANDS);
            case "/v1/commands/" + COMMAND_ID -> FakeService.json(200,
                "{\"commandId\":\"" + COMMAND_ID + "\",\"command\":\"play\",\"status\":\"running\"}");
            case "/actuator/health" -> healthy();
            default -> FakeService.status(404);
        });
        hue.script(request -> switch (request.path()) {
            case "/v1/state" -> FakeService.json(200, Bodies.HUE_STATE_WITH_STATUS);
            case "/v1/commands" -> FakeService.json(200, Bodies.HUE_COMMANDS);
            case "/actuator/health" -> healthy();
            default -> FakeService.json(404, "{\"type\":\"urn:home-control:problem:not-found\"}");
        });
        deck.script(request -> healthy());
    }

    private static List<String> targets(FakeService service) {
        return service.requests().stream().map(request -> request.path() + "?" + request.query()).toList();
    }

    @Test
    void theCommandsPageAsksEachServiceForItsListItsStateAndItsHealthAndTheDeckForItsHealth() {
        scriptCommands();

        CommandsReads reads = source(true, TestPatience.SOCKET).commands(CommandsQuery.NONE);

        assertThat(targets(sonos)).containsExactlyInAnyOrder("/v1/commands?limit=200", "/v1/state?",
            "/actuator/health?");
        assertThat(targets(hue)).containsExactlyInAnyOrder("/v1/commands?limit=200", "/v1/state?",
            "/actuator/health?");
        assertThat(targets(deck)).containsExactly("/actuator/health?");
        assertThat(reads.query()).isEqualTo(CommandsQuery.NONE);
        assertThat(((Read.Got<List<Outcome>>) reads.sonos().outcomes()).value()).hasSize(3);
        assertThat(((Read.Got<List<Outcome>>) reads.hue().outcomes()).value()).hasSize(3);
        assertThat(((Read.Got<SonosState>) reads.sonos().state()).value().rooms()).hasSize(1);
        assertThat(((Read.Got<HueState>) reads.hue().state()).value().groups()).hasSize(1);
        assertThat(reads.sonos().status()).isEqualTo(new Read.Got<>(new SonosStatus(true, 3, "ssdp", false, true, 2)));
        assertThat(reads.hue().status()).isEqualTo(new Read.Got<>(new HueStatus(false, true, false, 0)));
        assertThat(reads.sonos().health()).isEqualTo(new Read.Got<>(new Health("UP")));
        assertThat(reads.hue().health()).isEqualTo(new Read.Got<>(new Health("UP")));
        assertThat(reads.deckConfigured()).isTrue();
        assertThat(reads.deck()).isEqualTo(new Read.Got<>(new Health("UP")));
        assertThat(reads.detail()).isEqualTo(new Read.Missing<>(CommandsReads.NOT_READ));
    }

    @Test
    void everyReadOfTheCommandsPageCarriesTheClientIdAndNoOrigin() {
        scriptCommands();

        source(true, TestPatience.SOCKET).commands(CommandsQuery.NONE);

        assertThat(sonos.requests()).allSatisfy(request -> {
            assertThat(request.headers()).containsEntry("x-client-id", "admin").doesNotContainKey("origin");
            assertThat(request.method()).isEqualTo("GET");
        });
    }

    @Test
    void theClientAndResourceFiltersArePassedOnEncodedToBothServices() {
        scriptCommands();

        source(true, TestPatience.SOCKET).commands(new CommandsQuery("", "failed", "deck", "rooms/lounge", ""));

        assertThat(targets(sonos)).contains("/v1/commands?limit=200&client=deck&resource=rooms%2Flounge");
        assertThat(targets(hue)).contains("/v1/commands?limit=200&client=deck&resource=rooms%2Flounge");
    }

    @Test
    void theStatusFilterIsNeverSentBecauseItFiltersTheRead() {
        scriptCommands();

        source(true, TestPatience.SOCKET).commands(new CommandsQuery("", "failed", "", "", ""));

        assertThat(targets(sonos)).contains("/v1/commands?limit=200");
    }

    @Test
    void aServiceFilterReadsOnlyThatServicesListButBothServicesStateAndHealth() {
        scriptCommands();

        CommandsReads reads = source(true, TestPatience.SOCKET).commands(new CommandsQuery("hue", "", "", "", ""));

        assertThat(targets(sonos)).containsExactlyInAnyOrder("/v1/state?", "/actuator/health?");
        assertThat(targets(hue)).containsExactlyInAnyOrder("/v1/commands?limit=200", "/v1/state?",
            "/actuator/health?");
        assertThat(reads.sonos().outcomes()).isEqualTo(new Read.Missing<>(CommandsReads.NOT_READ));
        assertThat(reads.hue().outcomes()).isInstanceOf(Read.Got.class);
    }

    @Test
    void theDetailIsReadFromTheServiceTheQueryNames() {
        scriptCommands();

        CommandsReads reads = source(true, TestPatience.SOCKET)
            .commands(new CommandsQuery("sonos", "", "", "", COMMAND_ID));

        assertThat(targets(sonos)).contains("/v1/commands/" + COMMAND_ID + "?");
        assertThat(targets(hue)).noneMatch(target -> target.contains(COMMAND_ID));
        assertThat(((Read.Got<Outcome>) reads.detail()).value())
            .isEqualTo(new Outcome(COMMAND_ID, "play", "running", null, null, null, null, null, null, null));
    }

    @Test
    void aCommandTheServiceDoesNotKnowIsAStatus404Read() {
        scriptCommands();

        CommandsReads reads = source(true, TestPatience.SOCKET)
            .commands(new CommandsQuery("hue", "", "", "", COMMAND_ID));

        assertThat(targets(hue)).contains("/v1/commands/" + COMMAND_ID + "?");
        assertThat(reads.detail()).isEqualTo(new Read.Missing<>("status 404"));
        assertThat(reads.hue().outcomes()).isInstanceOf(Read.Got.class);
    }

    @Test
    void aServiceThatFailsCostsTheCommandsPageOnlyItsOwnReads() {
        scriptCommands();
        sonos.script(request -> FakeService.json(500, "{}"));

        CommandsReads reads = source(true, TestPatience.SOCKET).commands(CommandsQuery.NONE);

        assertThat(reads.sonos().outcomes()).isEqualTo(new Read.Missing<>("status 500"));
        assertThat(reads.sonos().state()).isEqualTo(new Read.Missing<>("status 500"));
        assertThat(reads.sonos().status()).isEqualTo(new Read.Missing<>("status 500"));
        assertThat(reads.sonos().health()).isEqualTo(new Read.Missing<>("status 500"));
        assertThat(reads.hue().outcomes()).isInstanceOf(Read.Got.class);
        assertThat(reads.deck()).isInstanceOf(Read.Got.class);
    }

    @Test
    void aBodyThatIsNotAListOfCommandsFailsOnlyThatRead() {
        scriptCommands();
        hue.script(request -> request.path().equals("/v1/commands") ? FakeService.json(200, "{}")
            : FakeService.json(200, Bodies.HUE_STATE_WITH_STATUS));

        CommandsReads reads = source(true, TestPatience.SOCKET).commands(CommandsQuery.NONE);

        assertThat(reads.hue().outcomes()).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
        assertThat(reads.hue().state()).isInstanceOf(Read.Got.class);
    }

    @Test
    void aServiceThatIsDownAnswersItsHealthBodyAndWithNoDeckNothingIsAskedOfIt() {
        scriptCommands();
        hue.script(request -> request.path().equals("/actuator/health")
            ? FakeService.json(503, "{\"status\":\"DOWN\"}") : FakeService.json(200, "{}"));

        CommandsReads reads = source(false, TestPatience.SOCKET).commands(CommandsQuery.NONE);

        assertThat(reads.hue().health()).isEqualTo(new Read.Got<>(new Health("DOWN")));
        assertThat(deck.requests()).isEmpty();
        assertThat(reads.deckConfigured()).isFalse();
    }

    @Test
    void everyReadOfTheCommandsPageIsAskedAtTheSameTime() throws InterruptedException {
        scriptCommands();
        sonos.script(request -> sonos.hold());
        hue.script(request -> hue.hold());
        deck.script(request -> deck.hold());
        AtomicReference<CommandsReads> result = new AtomicReference<>();
        Thread page = Thread.ofVirtual().start(() -> result.set(source(true, TestPatience.SOCKET)
            .commands(new CommandsQuery("hue", "", "", "", COMMAND_ID))));

        // Hue's list, state, health and the detail, Sonos's state and health, and the deck's health: all held, so only
        // a source that asks them all at once has every request in before any answer.
        hue.awaitRequests(4);
        sonos.awaitRequests(2);
        deck.awaitRequests(1);
        sonos.close();
        hue.close();
        deck.close();
        page.join(TestPatience.NETWORK);

        assertThat(page.isAlive()).as("the page read finished once the reads were released").isFalse();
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
