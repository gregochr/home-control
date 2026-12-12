package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.concurrent.ExecutorService;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.PactDslResponse;
import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * The art interactions of the sonos pact (STEP-8, 8d): an image whose type and tag are matched by pattern and whose
 * body is not matched, and the problem for a favourite that has none. The provider's state serves a 1 by 1 JPEG made
 * with ImageIO at test time, but Pact's MockMvc target cannot carry binary bytes back and its image body matcher
 * needs a detector the provider lacks. The two use different keys because the same request would be answered by the
 * first interaction.
 */
final class ArtPacts {

    static final String ART_STATE = "favourite radio_one has art";
    static final String NO_ART_STATE = "favourite quiet_one has no art";
    private static final String EXAMPLE_ID = "0123456789abcdef";
    private static final String ACCEPT = "image/jpeg, image/png";

    private ArtPacts() {
    }

    /**
     * Adds the two interactions.
     *
     * @param pact the pact so far
     * @return the pact with the art reads
     */
    static PactDslResponse add(PactDslResponse pact) {
        return pact.given(ART_STATE).uponReceiving("a read of a favourite's art").method("GET")
            .path("/v1/favourites/radio_one/art").headers("X-Client-Id", ReadsPacts.CLIENT, "Accept", ACCEPT)
            .willRespondWith().status(200).matchHeader("Content-Type", "image/(jpeg|png)", "image/jpeg")
            .matchHeader("ETag", "\"[0-9a-f]{16}\"", "\"" + EXAMPLE_ID + "\"")
            .given(NO_ART_STATE).uponReceiving("a read of the art of a favourite that has none").method("GET")
            .path("/v1/favourites/quiet_one/art").headers("X-Client-Id", ReadsPacts.CLIENT, "Accept", ACCEPT)
            .willRespondWith().status(404).headers(Map.of("Content-Type", "application/problem+json"))
            .body(ReadsPacts.object(problem -> {
                problem.stringType("type", "urn:home-control:problem:not-found");
                problem.stringValue("reason", "no-art");
            }));
    }

    /**
     * Makes both reads against the mock server: the image one plainly, so its headers can be read, and the other
     * through the relay.
     *
     * @param server the mock server
     * @param executor what the relay's calls run on
     */
    static void assertRead(MockServer server, ExecutorService executor) {
        HttpResponse<byte[]> image = get(server, "/v1/favourites/radio_one/art");
        assertThat(image.statusCode()).isEqualTo(200);
        assertThat(image.headers().firstValue("Content-Type")).hasValueSatisfying(
            type -> assertThat(type).matches("image/(jpeg|png)"));
        assertThat(image.headers().firstValue("ETag")).hasValue("\"" + EXAMPLE_ID + "\"");
        ArtRelay relay = new ArtRelay(URI.create(server.getUrl()),
            ServiceClient.httpClient(executor, TestPatience.SOCKET), ArtRelay.DEADLINE, ArtRelay.SLOT_WAIT,
            System::nanoTime);
        assertThat(relay.relay("/sonos/favourites/quiet_one", "v=" + EXAMPLE_ID))
            .isEqualTo(new ArtRelay.Answer.NotFound());
    }

    private static HttpResponse<byte[]> get(MockServer server, String path) {
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(HttpRequest.newBuilder(URI.create(server.getUrl() + path))
                .header("X-Client-Id", ReadsPacts.CLIENT).header("Accept", ACCEPT).timeout(TestPatience.SOCKET)
                .GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
