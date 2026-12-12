package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

import au.com.dius.pact.consumer.dsl.DslPart;
import au.com.dius.pact.consumer.dsl.LambdaDsl;
import au.com.dius.pact.consumer.dsl.LambdaDslObject;
import au.com.dius.pact.consumer.dsl.PactDslResponse;
import au.com.dius.pact.consumer.dsl.PactDslWithProvider;
import au.com.dius.pact.consumer.dsl.PactDslWithState;
import org.gregochr.home.admin.read.Outcome;
import org.gregochr.home.admin.read.OutcomeReader;
import org.gregochr.home.admin.read.Read;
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

    /** The client id the provider states send their commands with. */
    static final String CLIENT_SENT = "deck";

    /** The provider state of the list of outcomes. */
    static final String LEDGER_STATE = "recent outcomes: a failed command with its problem, a merged command and a "
        + "succeeded command";

    /** The provider state of the single outcome. */
    static final String FOUND_STATE = "a succeeded command is on record";

    /** The provider state of the unknown command: nothing is on record for the id. */
    static final String UNKNOWN_STATE = "no command is on record under the id asked for";

    /** A command id the consumer side uses as the example the provider replaces. */
    static final String EXAMPLE_ID = "00000000-0000-4000-8000-0000000000a1";

    /** An id no command has, for the {@code 404} interactions. */
    static final String UNKNOWN_ID = "00000000-0000-4000-8000-0000000000ff";

    /** The key of the provider state's parameter that holds the id of a command the state recorded. */
    static final String ID_KEY = "commandId";

    /**
     * Adds a read of the recent outcomes: {@code GET /v1/commands?limit=200}.
     *
     * @param pact the pact so far
     * @param description what the interaction is
     * @param state the provider state it needs
     * @param query the query string, which starts with {@code limit=200}
     * @param body the answer's JSON body
     * @return the pact so far, for the next interaction
     */
    static PactDslResponse listing(PactDslResponse pact, String description, String state, String query,
            DslPart body) {
        return pact.given(state).uponReceiving(description).method("GET").path("/v1/commands").query(query)
            .headers("X-Client-Id", CLIENT, "Accept", "application/json")
            .willRespondWith().status(200).headers(Map.of("Content-Type", "application/json")).body(body);
    }

    /**
     * Adds a read of one outcome whose id the provider state names.
     *
     * @param pact the pact so far
     * @param description what the interaction is
     * @param state the provider state it needs, which returns {@link #ID_KEY}
     * @param body the answer's JSON body
     * @return the pact so far, for the next interaction
     */
    static PactDslResponse found(PactDslResponse pact, String description, String state, DslPart body) {
        return pact.given(state).uponReceiving(description).method("GET")
            .pathFromProviderState("/v1/commands/${" + ID_KEY + "}", "/v1/commands/" + EXAMPLE_ID)
            .headers("X-Client-Id", CLIENT, "Accept", "application/json")
            .willRespondWith().status(200).headers(Map.of("Content-Type", "application/json")).body(body);
    }

    /**
     * Adds a read of a command the service has no outcome for: a {@code 404} problem.
     *
     * @param pact the pact so far
     * @param description what the interaction is
     * @param state the provider state it needs
     * @return the pact so far, for the next interaction
     */
    static PactDslResponse unknown(PactDslResponse pact, String description, String state) {
        return pact.given(state).uponReceiving(description).method("GET").path("/v1/commands/" + UNKNOWN_ID)
            .headers("X-Client-Id", CLIENT, "Accept", "application/json")
            .willRespondWith().status(404).headers(Map.of("Content-Type", "application/problem+json"))
            .body(object(problem -> problem.stringType("type", "urn:home-control:problem:not-found")));
    }

    /**
     * Writes the fields every outcome the app reads has, each of an example's shape and the status a literal. The
     * resource is in the listing only, so the listing's items add it.
     *
     * @param outcome the outcome object
     * @param id the example id of the command
     * @param status the status this outcome has
     * @return the object, for the fields only this outcome has
     */
    static LambdaDslObject outcome(LambdaDslObject outcome, String id, String status) {
        outcome.uuid("commandId", UUID.fromString(id));
        outcome.stringType("command", "on");
        outcome.stringValue("status", status);
        outcome.stringType("clientId", "deck");
        outcome.stringType("enqueuedAt", "2026-12-12T10:00:00Z");
        return outcome;
    }

    /**
     * Adds the interactions about commands to a pact: the recent outcomes, those of one client on one resource, one
     * outcome and one that is unknown.
     *
     * @param pact the pact so far
     * @param resource a resource the ledger state's commands were sent to, such as {@code rooms/lounge}
     * @param ledgerState the provider state of the list: a failed command, a merged one and a succeeded one
     * @param foundState the provider state of the single outcome, which returns {@link #ID_KEY}
     * @param unknownState the provider state of the unknown id
     * @return the pact so far
     */
    static PactDslResponse commands(PactDslResponse pact, String resource, String ledgerState, String foundState,
            String unknownState) {
        PactDslResponse listed = listing(pact, "a read of the recent outcomes", ledgerState, "limit=200",
            object(body -> body.arrayContaining("commands", list -> {
                list.object(failed -> {
                    failed.stringType("resource", "rooms/lounge");
                    outcome(failed, "00000000-0000-4000-8000-0000000000a1", "failed");
                    failed.stringType("finishedAt", "2026-12-12T10:00:03Z");
                    failed.object("problem", problem -> {
                        problem.stringType("type", "urn:home-control:problem:device-offline");
                        problem.stringType("detail", "The device did not answer");
                    });
                });
                list.object(merged -> {
                    merged.stringType("resource", "rooms/lounge");
                    outcome(merged, "00000000-0000-4000-8000-0000000000a2", "merged");
                    merged.uuid("intoCommandId", UUID.fromString("00000000-0000-4000-8000-0000000000a3"));
                });
                list.object(done -> {
                    done.stringType("resource", "rooms/lounge");
                    outcome(done, "00000000-0000-4000-8000-0000000000a3", "succeeded");
                    done.stringType("finishedAt", "2026-12-12T10:00:02Z");
                });
            })));
        PactDslResponse filtered = listing(listed, "a read of the recent outcomes of one client on one resource",
            ledgerState, "limit=200&client=" + CLIENT_SENT + "&resource=" + resource,
            object(body -> body.arrayContaining("commands", list -> list.object(failed -> {
                outcome(failed, "00000000-0000-4000-8000-0000000000a1", "failed");
                failed.stringValue("resource", resource);
                failed.stringValue("clientId", CLIENT_SENT);
            }))));
        return unknown(found(filtered, "a read of one outcome", foundState, object(body -> {
            outcome(body, EXAMPLE_ID, "succeeded");
            body.stringType("finishedAt", "2026-12-12T10:00:02Z");
        })), "a read of a command the service has no outcome for", unknownState);
    }

    /**
     * Reads the three commands interactions through the app's own client and readers, and checks what they got.
     *
     * @param client the client of the mock server
     * @param resource the resource the filtered read asks about
     */
    static void assertCommandsRead(ServiceClient client, String resource) {
        List<Outcome> own = ((Read.Got<List<Outcome>>) client
            .get("/v1/commands?limit=200&client=" + CLIENT_SENT + "&resource=" + encode(resource), "commands")
            .flatMap(OutcomeReader::list)).value();
        assertThat(own).isNotEmpty().allSatisfy(each -> {
            assertThat(each.clientId()).isEqualTo(CLIENT_SENT);
            assertThat(each.resource()).isEqualTo(resource);
        });
        List<Outcome> list = ((Read.Got<List<Outcome>>) client.get("/v1/commands?limit=200", "commands")
            .flatMap(OutcomeReader::list)).value();
        Outcome failed = byStatus(list, "failed");
        assertThat(failed.problem().type()).isEqualTo("urn:home-control:problem:device-offline");
        assertThat(failed.problem().detail()).isEqualTo("The device did not answer");
        assertThat(failed.resource()).isEqualTo("rooms/lounge");
        assertThat(byStatus(list, "succeeded").resource()).isEqualTo("rooms/lounge");
        assertThat(failed.clientId()).isEqualTo("deck");
        assertThat(failed.finishedAt()).isEqualTo("2026-12-12T10:00:03Z");
        assertThat(byStatus(list, "merged").intoCommandId()).isEqualTo("00000000-0000-4000-8000-0000000000a3");
        assertThat(byStatus(list, "succeeded").finishedAt()).isEqualTo("2026-12-12T10:00:02Z");
        Outcome one = ((Read.Got<Outcome>) client.get("/v1/commands/" + EXAMPLE_ID, "command")
            .flatMap(OutcomeReader::one)).value();
        assertThat(one.commandId()).isEqualTo(EXAMPLE_ID);
        assertThat(one.status()).isEqualTo("succeeded");
        assertThat(client.get("/v1/commands/" + UNKNOWN_ID, "command")).isEqualTo(new Read.Missing<>("status 404"));
    }

    private static String encode(String resource) {
        return URLEncoder.encode(resource, StandardCharsets.UTF_8);
    }

    private static Outcome byStatus(List<Outcome> list, String status) {
        return list.stream().filter(outcome -> outcome.status().equals(status)).findFirst().orElseThrow();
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
