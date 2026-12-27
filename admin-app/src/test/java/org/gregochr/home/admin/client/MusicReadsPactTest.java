package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.DslPart;
import au.com.dius.pact.consumer.dsl.PactDslResponse;
import au.com.dius.pact.consumer.dsl.PactDslWithProvider;
import au.com.dius.pact.consumer.junit.MockServerConfig;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;
import au.com.dius.pact.core.model.annotations.Pact;
import org.gregochr.home.admin.read.MusicCatalogue;
import org.gregochr.home.admin.read.MusicEntry;
import org.gregochr.home.admin.read.MusicLibrary;
import org.gregochr.home.admin.read.MusicProblem;
import org.gregochr.home.admin.read.MusicReader;
import org.gregochr.home.admin.read.MusicResult;
import org.gregochr.home.admin.read.Read;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * What the admin app reads from music-service (STEP-12B section 8, 12.3e): the list's status and problems, its
 * catalogue, a search's answers and the problems a search can give. music-service verifies the file in
 * {@code MusicAdminPactTest}. The search terms are made up and are the provider states' keys to how each is answered.
 */
@Tag("pact")
@ExtendWith(PactConsumerTestExt.class)
class MusicReadsPactTest {

    static final String PROVIDER = "music-service";
    static final String STALE_STATE = "the list file has a mistake in one entry, so the last good list is served";
    static final String CATALOGUE_STATE = "the list has a station and a shuffled playlist and Apple can be searched";
    static final String FOUND_STATE = "apple has an album and its artist for the term";
    static final String LINK_STATE = "apple can be searched";
    static final String BUSY_STATE = "every turn to ask apple is taken";
    static final String DOWN_STATE = "apple does not answer";
    static final String REFUSED_STATE = "the term is one the service refuses";
    static final String ITEM_ID = "1234567890";
    static final String PLAYLIST = "pl.0123456789abcdef0123456789abcdef";
    static final String LINK = "https://music.apple.com/gb/playlist/dinner/" + PLAYLIST;

    private static final String SEARCH = "/v1/search";

    private static PactDslResponse search(PactDslResponse pact, String description, String state, String type,
            String term, int status, DslPart body) {
        String contentType = status == 200 ? "application/json" : "application/problem+json";
        return pact.given(state).uponReceiving(description).method("GET").path(SEARCH)
            .matchQuery("provider", "apple-music").matchQuery("type", type).matchQuery("q", Pattern.quote(term), term)
            .headers("X-Client-Id", ReadsPacts.CLIENT, "Accept", "application/json")
            .willRespondWith().status(status).headers(Map.of("Content-Type", contentType)).body(body);
    }

    private static DslPart problem(String slug) {
        return ReadsPacts.object(body -> body.stringValue("type", "urn:home-control:problem:" + slug));
    }

    @Pact(consumer = "admin-app", provider = PROVIDER)
    V4Pact readsPact(PactDslWithProvider builder) {
        PactDslResponse state = ReadsPacts.read(builder, "a read of the list's status", STALE_STATE, "/v1/state",
            ReadsPacts.object(body -> body.object("resources", resources -> resources.object("library/home",
                home -> home.object("reported", reported -> {
                    reported.stringValue("list", "stale");
                    reported.minArrayLike("problems", 1, 1, problem -> {
                        problem.integerType("line", 3);
                        problem.stringValue("key", "dinner");
                        problem.stringType("reason", "item-or-link");
                    });
                })))));
        PactDslResponse catalogue = ReadsPacts.then(state, "a read of the list", CATALOGUE_STATE, "/v1/catalogue",
            ReadsPacts.object(body -> {
                // One of each among the others: a station has no shuffle, and Global Player offers no search.
                body.arrayContaining("entries", entries -> entries.object(entry -> {
                    entry.stringValue("key", "dinner");
                    entry.stringType("name", "Dinner");
                    entry.object("item", item -> {
                        item.stringValue("provider", "apple-music");
                        item.stringValue("type", "playlist");
                        item.stringType("id", PLAYLIST);
                    });
                    entry.booleanType("shuffle", true);
                    entry.nullValue("artist");
                }));
                body.arrayContaining("providers", providers -> providers.object(provider -> {
                    provider.stringValue("provider", "apple-music");
                    provider.array("search", search -> {
                        search.stringValue("album");
                        search.stringValue("track");
                    });
                }));
            }));
        PactDslResponse found = search(catalogue, "a search for albums", FOUND_STATE, "album", "an album", 200,
            ReadsPacts.object(body -> body.minArrayLike("results", 1, 1, result -> {
                result.object("item", item -> {
                    item.stringValue("provider", "apple-music");
                    item.stringValue("type", "album");
                    item.stringType("id", ITEM_ID);
                });
                result.stringType("name", "An album");
                result.stringType("artist", "An artist");
            })));
        PactDslResponse link = search(found, "a search for a share link", LINK_STATE, "album", LINK, 200,
            ReadsPacts.object(body -> body.minArrayLike("results", 1, 1, result -> {
                result.object("item", item -> {
                    item.stringValue("provider", "apple-music");
                    item.stringValue("type", "playlist");
                    item.stringValue("id", PLAYLIST);
                });
                result.nullValue("name");
                result.nullValue("artist");
            })));
        PactDslResponse busy = search(link, "a search when no turn comes", BUSY_STATE, "track", "busy words", 503,
            problem("busy"));
        PactDslResponse down = search(busy, "a search Apple does not answer", DOWN_STATE, "track", "silent words",
            503, problem("source-unavailable"));
        return search(down, "a search the service refuses", REFUSED_STATE, "track", "refused words", 400,
            problem("invalid-request")).toPact(V4Pact.class);
    }

    @Test
    @PactTestFor(pactMethod = "readsPact", pactVersion = PactSpecVersion.V4)
    @MockServerConfig(hostInterface = "127.0.0.1")
    void theAppReadsEverythingItShows(MockServer server) {
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            ServiceClient client = ReadsPacts.client(executor, URI.create(server.getUrl()), "music");

            MusicLibrary library = value(client.get("/v1/state", "state").flatMap(MusicReader::library));
            assertThat(library.list()).isEqualTo("stale");
            assertThat(library.problems()).containsExactly(new MusicProblem(3, "dinner", "item-or-link"));

            MusicCatalogue catalogue = value(client.get("/v1/catalogue", "catalogue").flatMap(MusicReader::catalogue));
            assertThat(catalogue.entries()).containsExactly(
                new MusicEntry("dinner", "Dinner", "apple-music", "playlist", PLAYLIST, true, ""));
            assertThat(catalogue.searchable()).isTrue();

            assertThat(results(client, "album", "an+album")).containsExactly(
                new MusicResult("apple-music", "album", ITEM_ID, "An album", "An artist"));
            assertThat(results(client, "album", URLEncoder.encode(LINK, StandardCharsets.UTF_8))).containsExactly(
                    new MusicResult("apple-music", "playlist", PLAYLIST, "", ""));
            assertThat(search(client, "busy+words")).isEqualTo(new Read.Missing<>("problem busy"));
            assertThat(search(client, "silent+words")).isEqualTo(new Read.Missing<>("problem source-unavailable"));
            assertThat(search(client, "refused+words")).isEqualTo(new Read.Missing<>("problem invalid-request"));
        }
    }

    private static <T> T value(Read<T> read) {
        return ((Read.Got<T>) read).value();
    }

    private static Read<List<MusicResult>> search(ServiceClient client, String term) {
        return client.getNamingProblems(SEARCH + "?provider=apple-music&type=track&q=" + term, "search")
            .flatMap(MusicReader::search);
    }

    private static List<MusicResult> results(ServiceClient client, String type, String term) {
        return value(client.getNamingProblems(SEARCH + "?provider=apple-music&type=" + type + "&q=" + term, "search")
            .flatMap(MusicReader::search));
    }
}
