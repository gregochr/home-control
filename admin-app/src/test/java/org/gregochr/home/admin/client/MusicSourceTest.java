package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.Health;
import org.gregochr.home.admin.read.MusicHealth;
import org.gregochr.home.admin.read.MusicPageReads;
import org.gregochr.home.admin.read.MusicQuery;
import org.gregochr.home.admin.read.MusicResult;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.testing.Bodies;
import org.gregochr.home.admin.testing.FakeService;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What the source asks music-service, and when it asks it nothing. */
class MusicSourceTest {

    private static final String RESULT = "{\"results\":[{\"item\":{\"provider\":\"apple-music\",\"type\":\"album\","
        + "\"id\":\"12\"},\"name\":\"An album\",\"artist\":\"Ann\"}]}";

    private static final String NO_SEARCH = "{\"providers\":[{\"provider\":\"apple-music\",\"search\":[]}]}";

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final FakeService sonos = start();
    private final FakeService hue = start();
    private final FakeService music = start();

    private static FakeService start() {
        try {
            return new FakeService();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @BeforeEach
    void allWell() {
        sonos.script(request -> FakeService.json(200, Bodies.SONOS_STATE));
        hue.script(request -> FakeService.json(200, Bodies.HUE_STATE));
        music.script(this::musicAnswer);
    }

    private FakeService.Reply musicAnswer(FakeService.Request request) {
        return switch (request.path()) {
            case "/v1/state" -> FakeService.json(200, Bodies.MUSIC_STATE);
            case "/v1/catalogue" -> FakeService.json(200, Bodies.MUSIC_CATALOGUE);
            case "/actuator/health" -> FakeService.json(200, "{\"status\":\"UP\"}");
            default -> FakeService.json(200, RESULT);
        };
    }

    @AfterEach
    void stop() {
        sonos.close();
        hue.close();
        music.close();
        executor.close();
    }

    private ServiceClient client(String name, URI base) {
        return new ServiceClient(name, base, ServiceClient.httpClient(executor, TestPatience.SOCKET),
            TestPatience.SOCKET);
    }

    private HttpServiceSource source(Optional<MusicClients> musicClients) {
        return new HttpServiceSource(client("sonos", sonos.base()),
            client("hue", hue.base()), Optional.empty(), musicClients, executor);
    }

    private HttpServiceSource source() {
        return source(Optional.of(new MusicClients(client("music", music.base()),
            client("music", music.base()))));
    }

    private static MusicQuery query(String type, String q) {
        return MusicQuery.parse(null, type, q, null, text -> false);
    }

    @Test
    void anOpenedPageReadsTheListAndTheHealthAndSearchesNothing() {
        MusicPageReads reads = source().music(query(null, null));

        assertThat(music.requests()).extracting(FakeService.Request::path)
            .containsExactlyInAnyOrder("/v1/state", "/v1/catalogue", "/actuator/health");
        assertThat(music.requests()).allSatisfy(request -> {
            assertThat(request.method()).isEqualTo("GET");
            assertThat(request.headers()).containsEntry("x-client-id", "admin").doesNotContainKey("origin");
        });
        assertThat(reads.music()).isEqualTo(new MusicHealth(true, new Read.Got<>(new Health("UP"))));
        assertThat(reads.data().library()).isInstanceOf(Read.Got.class);
        assertThat(reads.data().catalogue()).isInstanceOf(Read.Got.class);
        assertThat(reads.data().search()).isEqualTo(new Read.Missing<>(CommandsReads.NOT_READ));
        assertThat(reads.sonosState()).isInstanceOf(Read.Got.class);
        assertThat(reads.hueState()).isInstanceOf(Read.Got.class);
    }

    @Test
    void aSearchIsAskedOnceWithTheTermEncodedAsAQueryValue() {
        MusicPageReads reads = source().music(query("track", "a&b=c d #%+é"));

        assertThat(music.requests()).filteredOn(request -> request.path().equals("/v1/search")).singleElement()
            .satisfies(request -> assertThat(request.query()).isEqualTo(
                "provider=apple-music&type=track&q=a%26b%3Dc+d+%23%25%2B%C3%A9"));
        assertThat(reads.data().search()).isEqualTo(new Read.Got<>(
            List.of(new MusicResult("apple-music", "album", "12", "An album", "Ann"))));
    }

    /** The reads' client is pointed at a service that answers no search, so the search must have used its own. */
    @Test
    void theSearchIsAskedByTheSearchClientAndTheRestByTheReadsClient() throws IOException {
        try (FakeService searches = new FakeService()) {
            searches.script(this::musicAnswer);
            MusicClients clients = new MusicClients(client("music", music.base()), client("music", searches.base()));

            source(Optional.of(clients)).music(query(null, "x"));

            assertThat(searches.requests()).extracting(FakeService.Request::path).containsExactly("/v1/search");
            assertThat(music.requests()).extracting(FakeService.Request::path).doesNotContain("/v1/search");
        }
    }

    @Test
    void aRefusedQueryAsksForNoSearch() {
        source().music(MusicQuery.parse(null, null, "x", "cross-site", text -> false));
        source().music(query("playlist", "x"));

        assertThat(music.requests()).extracting(FakeService.Request::path).doesNotContain("/v1/search");
    }

    @Test
    void aCatalogueThatSaysNothingCanBeSearchedMeansNoSearch() {
        music.script(request -> request.path().equals("/v1/catalogue") ? FakeService.json(200, NO_SEARCH)
            : musicAnswer(request));

        MusicPageReads reads = source().music(query(null, "x"));

        assertThat(music.requests()).extracting(FakeService.Request::path).doesNotContain("/v1/search");
        assertThat(reads.data().search()).isEqualTo(new Read.Missing<>(CommandsReads.NOT_READ));
    }

    @Test
    void aCatalogueThatCannotBeReadStillSearches() {
        music.script(request -> request.path().equals("/v1/catalogue") ? FakeService.status(500)
            : musicAnswer(request));

        MusicPageReads reads = source().music(query(null, "x"));

        assertThat(reads.data().search()).isInstanceOf(Read.Got.class);
    }

    @Test
    void anUnsetMusicServiceIsAskedNothingAndCostsNoOtherPageAnything() {
        HttpServiceSource source = source(Optional.empty());

        MusicPageReads page = source.music(query(null, "x"));
        DevicesReads devices = source.devices();
        CommandsReads commands = source.commands(CommandsQuery.NONE);

        assertThat(music.requests()).isEmpty();
        assertThat(page.music()).isEqualTo(MusicHealth.NONE);
        assertThat(page.data().library()).isEqualTo(new Read.Missing<>(MusicHealth.NOT_CONFIGURED));
        assertThat(page.data().catalogue()).isEqualTo(new Read.Missing<>(MusicHealth.NOT_CONFIGURED));
        assertThat(page.data().search()).isEqualTo(new Read.Missing<>(CommandsReads.NOT_READ));
        assertThat(devices.music()).isEqualTo(MusicHealth.NONE);
        assertThat(commands.music().health()).isEqualTo(MusicHealth.NONE);
        assertThat(commands.music().library()).isEqualTo(new Read.Missing<>(MusicHealth.NOT_CONFIGURED));
    }

    @Test
    void theOtherPagesReadOnlyTheHealthAndTheCommandsPageTheStateToo() {
        HttpServiceSource source = source();

        assertThat(source.devices().music().health()).isEqualTo(new Read.Got<>(new Health("UP")));
        assertThat(music.requests()).extracting(FakeService.Request::path).containsExactly("/actuator/health");

        assertThat(source.commands(CommandsQuery.NONE).music().library()).isInstanceOf(Read.Got.class);
        assertThat(music.requests()).extracting(FakeService.Request::path)
            .containsExactlyInAnyOrder("/actuator/health", "/actuator/health", "/v1/state");
    }

    @Test
    void aMusicServiceThatIsDownCostsOnlyItsOwnReads() {
        music.close();

        DevicesReads devices = source().devices();
        MusicPageReads page = source().music(query(null, "x"));

        assertThat(devices.music().health()).isEqualTo(new Read.Missing<>(Read.UNREACHABLE));
        assertThat(devices.sonosState()).isInstanceOf(Read.Got.class);
        assertThat(page.data().search()).isEqualTo(new Read.Missing<>(Read.UNREACHABLE));
        assertThat(page.sonosState()).isInstanceOf(Read.Got.class);
    }
}
