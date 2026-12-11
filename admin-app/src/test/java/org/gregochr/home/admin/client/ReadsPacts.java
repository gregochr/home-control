package org.gregochr.home.admin.client;

import java.net.URI;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

import au.com.dius.pact.consumer.dsl.DslPart;
import au.com.dius.pact.consumer.dsl.LambdaDsl;
import au.com.dius.pact.consumer.dsl.LambdaDslObject;
import au.com.dius.pact.consumer.dsl.PactDslResponse;
import au.com.dius.pact.consumer.dsl.PactDslWithProvider;
import au.com.dius.pact.consumer.dsl.PactDslWithState;
import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * What the admin app reads from a service's {@code GET /v1/state} and {@code GET /v1/catalogue}, written with Pact's
 * DSL alone (never the services' own types, or the pacts would test the producer against itself).
 *
 * <p>A pact says only what the readers use. A value an interaction is named for (a room being online or gone) is a
 * literal; anything incidental (a volume, a title, a name) is matched by type, each with a fixed example, so that every
 * run writes the same bytes. Fields the readers do not use are not in the pacts. {@code desired} and
 * {@code pendingCommandId} exist only while a command runs, so the provider state of an interaction that shows them
 * holds a command at its device until the interaction has been verified.
 */
final class ReadsPacts {

    /** The client id the app sends, which both services' pacts name. */
    static final String CLIENT = "admin";

    private ReadsPacts() {
    }

    /**
     * Adds the request the app sends and the answer it needs, a {@code 200} JSON body.
     *
     * @param builder the pact being built
     * @param description what the interaction is
     * @param state the provider state it needs
     * @param path the path asked for
     * @param body the answer's JSON body
     * @return the pact so far, for the next interaction
     */
    static PactDslResponse read(PactDslWithProvider builder, String description, String state, String path,
            DslPart body) {
        return respond(builder.given(state), description, path, body);
    }

    /**
     * Adds a further interaction to a pact.
     *
     * @param pact the pact so far
     * @param description what the interaction is
     * @param state the provider state it needs
     * @param path the path asked for
     * @param body the answer's JSON body
     * @return the pact so far, for the next interaction
     */
    static PactDslResponse then(PactDslResponse pact, String description, String state, String path, DslPart body) {
        return respond(pact.given(state), description, path, body);
    }

    private static PactDslResponse respond(PactDslWithState given, String description, String path, DslPart body) {
        return given.uponReceiving(description).method("GET").path(path)
            .headers("X-Client-Id", CLIENT, "Accept", "application/json")
            .willRespondWith().status(200).headers(Map.of("Content-Type", "application/json")).body(body);
    }

    /**
     * A JSON object body.
     *
     * @param fields what it holds
     * @return the body
     */
    static DslPart object(Consumer<LambdaDslObject> fields) {
        return LambdaDsl.newJsonBody(fields::accept).build();
    }

    /**
     * A client of a mock server, as the app builds its own.
     *
     * @param executor what the client's calls run on
     * @param base the mock server's address
     * @param service the service's name, for the client's messages
     * @return the client
     */
    static ServiceClient client(ExecutorService executor, URI base, String service) {
        return new ServiceClient(service, base, ServiceClient.httpClient(executor, TestPatience.SOCKET),
            TestPatience.SOCKET);
    }
}
