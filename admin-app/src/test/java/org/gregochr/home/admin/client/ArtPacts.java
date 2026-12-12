package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicReference;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.PactDslResponse;
import org.gregochr.home.platform.core.http.DeadlineExchange;
import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Ticker;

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
     * Makes both reads through the relay itself, so the mock server verifies the request the relay really sends (its
     * path, {@code Accept} and {@code X-Client-Id}). The image interaction has no body, so the relay answers nothing
     * for it; what the service said is read off the exchange the relay made, with the real exchange underneath.
     *
     * @param server the mock server
     * @param executor what the relay's calls run on
     */
    static void assertRead(MockServer server, ExecutorService executor) {
        DeadlineExchange real = new DeadlineExchange(ServiceClient.httpClient(executor, TestPatience.SOCKET),
            ArtRelay.MAX_BODY_BYTES);
        AtomicReference<Exchange> seen = new AtomicReference<>();
        ArtRelay relay = new ArtRelay(URI.create(server.getUrl()), (request, deadline) -> {
            Exchange outcome = real.send(request, deadline);
            seen.set(outcome);
            return outcome;
        }, ArtRelay.DEADLINE, ArtRelay.SLOT_WAIT, Ticker.system(), ArtRelay.MEMORY_MAX);

        assertThat(relay.relay("/sonos/favourites/radio_one", "v=" + EXAMPLE_ID))
            .as("the mock sends no body, so there is no image to relay").isEqualTo(new ArtRelay.Answer.NotFound());
        assertThat(seen.get()).isInstanceOfSatisfying(Exchange.Answered.class, answered -> {
            assertThat(answered.status()).isEqualTo(200);
            assertThat(answered.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).matches("image/(jpeg|png)"));
            assertThat(answered.headers().firstValue("ETag")).hasValue("\"" + EXAMPLE_ID + "\"");
        });
        assertThat(relay.relay("/sonos/favourites/quiet_one", "v=" + EXAMPLE_ID))
            .isEqualTo(new ArtRelay.Answer.NotFound());
        assertThat(seen.get()).isInstanceOfSatisfying(Exchange.Answered.class,
            answered -> assertThat(answered.status()).isEqualTo(404));
    }
}
