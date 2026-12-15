package org.gregochr.home.deck.events;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;

import au.com.dius.pact.consumer.dsl.DslPart;
import au.com.dius.pact.consumer.dsl.LambdaDsl;
import au.com.dius.pact.consumer.dsl.LambdaDslObject;
import au.com.dius.pact.consumer.dsl.PactBuilder;
import au.com.dius.pact.consumer.dsl.RegexpMatcher;

/**
 * The parts of an event envelope as the adapter's pacts say it, written with Pact's DSL alone: never the platform's
 * codec or state types, or the pacts would test the producer against itself.
 *
 * <p>What a pact says is only what {@link EnvelopeDecoder} and its views read. A discriminator or a value the
 * interaction is named for is a <em>literal</em> (so a provider that sends another one fails), and only an incidental
 * value (a brightness, a volume, a title) is matched by type. {@code epoch}, {@code finishedAt} and {@code seq} are
 * matched by regular expression (a {@code seq} is any non-negative integer), each with a fixed example, so that every
 * run writes the same bytes. {@code ts}, {@code id} and {@code pendingCommandId} are not read and are not in the
 * pacts, so the services stay free to change them.
 */
final class PactBodies {

    /** The epoch every example event carries: a UUID, as the services write it. */
    static final String EPOCH = "00000000-0000-4000-8000-000000000001";

    /** The client id of the deck's buttons, the only one whose failed commands the adapter shows. */
    static final String DECK = "deck";

    /** The example {@code Retry-After}, which the consumer test expects the adapter to wait. */
    static final Duration RETRY_AFTER = Duration.ofSeconds(30);

    private static final String UUID_REGEX = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    /** What {@code finishedAt} looks like on the wire: ISO-8601 UTC with exactly three digits of fraction. */
    private static final String FINISHED_AT_REGEX = "\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}Z";

    private static final String FINISHED_AT = "2026-12-10T12:00:00.000Z";

    private static final String PROBLEM_PREFIX = "urn:home-control:problem:";

    private static final String RAMP_STARTS = "2026-12-14T22:00:00.000Z";
    private static final String RAMP_ENDS = "2026-12-14T22:35:00.000Z";

    private PactBodies() {
    }

    private static DslPart envelope(String type, int seq, String resource, Consumer<LambdaDslObject> data) {
        return LambdaDsl.newJsonBody(body -> {
            body.stringValue("type", type);
            body.integerMatching("seq", "\\d+", seq);
            body.stringMatcher("epoch", UUID_REGEX, EPOCH);
            if (resource != null) {
                body.stringValue("resource", resource);
            }
            if (data != null) {
                body.object("data", data);
            }
        }).build();
    }

    /**
     * A snapshot of the given resources.
     *
     * @param seq the example sequence number; any integer matches
     * @param resources what to say about {@code data.resources}
     * @return the body
     */
    static DslPart snapshot(int seq, Consumer<LambdaDslObject> resources) {
        return envelope("snapshot", seq, null, data -> data.object("resources", resources));
    }

    /**
     * A state event for a resource.
     *
     * @param seq the example sequence number
     * @param resource the resource path, a literal
     * @param data what to say about {@code data}: its {@code reported} and {@code desired}
     * @return the body
     */
    static DslPart state(int seq, String resource, Consumer<LambdaDslObject> data) {
        return envelope("state", seq, resource, data);
    }

    /**
     * Says that a state has no ramp: {@code "ramp": null}, which every state carries when nothing ramps (step 9).
     * The adapter reads no ramp, so what it sends is only that the member may be there.
     *
     * @param data the state's {@code data}
     */
    static void noRamp(LambdaDslObject data) {
        data.nullValue("ramp");
    }

    /**
     * Says that a state has a ramp, as a service writes one (STEP-9 2.7). The adapter reads nothing of it; the member
     * is in the pact so that a service's real {@code RampState} is verified against it, and a consumer test proves the
     * adapter's mirror is the same with or without it.
     *
     * @param data the state's {@code data}
     * @param mirek true for a Hue ramp, which moves colour temperature too; false for a Sonos one, where the mirek
     *     members are null
     * @param problem true when the last point failed, so {@code lastProblem} is an object; false when it is null
     */
    static void ramp(LambdaDslObject data, boolean mirek, boolean problem) {
        data.object("ramp", ramp -> {
            ramp.stringType("commandId", "00000000-0000-4000-8000-000000000042");
            ramp.stringMatcher("rampKey", "[A-Za-z0-9._-]{1,64}", "dusk-1");
            ramp.stringMatcher("curve", "cubic|linear|logarithmic|wake", "cubic");
            ramp.numberType("from", mirek ? new BigDecimal("60.00") : new BigDecimal(40));
            ramp.numberType("to", mirek ? new BigDecimal("0.00") : BigDecimal.ZERO);
            if (mirek) {
                ramp.integerType("mirekFrom", 222);
                ramp.integerType("mirekTo", 500);
            } else {
                ramp.nullValue("mirekFrom");
                ramp.nullValue("mirekTo");
            }
            ramp.integerType("durationMs", 2_100_000);
            ramp.stringMatcher("startAt", FINISHED_AT_REGEX, RAMP_STARTS);
            ramp.stringMatcher("endAt", FINISHED_AT_REGEX, RAMP_ENDS);
            ramp.booleanType("thenOff", true);
            ramp.stringMatcher("state", "scheduled|running|ending", "running");
            ramp.integerType("failures", problem ? 1 : 0);
            if (problem) {
                ramp.object("lastProblem", last -> {
                    last.stringMatcher("type", "urn:home-control:problem:[a-z-]+", PROBLEM_PREFIX + "device-timeout");
                    last.stringType("failedStep", "ramp/end");
                });
            } else {
                ramp.nullValue("lastProblem");
            }
        });
    }

    /**
     * A state event whose {@code reported} has one literal boolean member and nothing else.
     *
     * @param seq the example sequence number
     * @param resource the resource path
     * @param member the member of {@code reported}
     * @param value its literal value
     * @return the body
     */
    static DslPart stateReporting(int seq, String resource, String member, boolean value) {
        return state(seq, resource, data -> data.object("reported", reported -> reported.booleanValue(member, value)));
    }

    /**
     * A command event of a final status.
     *
     * @param seq the example sequence number
     * @param resource the resource path the command ran on
     * @param command the command's name
     * @param status the final status
     * @param more what else to say about {@code data}, such as the problem of a failure, or null
     * @return the body
     */
    static DslPart command(int seq, String resource, String command, String status, Consumer<LambdaDslObject> more) {
        return envelope("command", seq, resource, data -> {
            data.stringValue("command", command);
            data.stringValue("status", status);
            data.stringValue("clientId", DECK);
            data.stringMatcher("finishedAt", FINISHED_AT_REGEX, FINISHED_AT);
            if (more != null) {
                more.accept(data);
            }
        });
    }

    /**
     * A failed command event, which names the problem it failed with.
     *
     * @param seq the example sequence number
     * @param resource the resource path the command ran on
     * @param command the command's name
     * @param problem the last segment of the problem type, such as {@code device-offline}
     * @return the body
     */
    static DslPart failedCommand(int seq, String resource, String command, String problem) {
        return command(seq, resource, command, "failed",
            data -> data.object("problem", type -> type.stringValue("type", PROBLEM_PREFIX + problem)));
    }

    /**
     * An event the adapter does not read beyond its place in the run.
     *
     * @param seq the example sequence number
     * @return the body: its type, epoch and sequence number, nothing else
     */
    static DslPart occurrence(int seq) {
        return envelope("occurrence", seq, null, null);
    }

    /**
     * Adds one message interaction: a description, the provider state it needs and the body, as JSON.
     *
     * @param builder the pact being built
     * @param description what the message is
     * @param state the provider state the message needs
     * @param body the message's content
     */
    static void message(PactBuilder builder, String description, String state, DslPart body) {
        builder.expectsToReceiveMessageInteraction(description, interaction -> interaction.state(state)
            .withContents(contents -> contents.withContent(body)
                .withMetadata(Map.of("contentType", "application/json"))));
    }

    /**
     * Adds the one HTTP interaction of a pact: a refused open of the event stream. The request is what the adapter
     * sends; the answer is matched on its status and its {@code Retry-After} alone, never on the body or the content
     * type, so a service is free to word its problem as it likes.
     *
     * @param builder the pact being built
     * @param description what the interaction is
     * @param state the provider state that fills the address's subscriber slots
     */
    static void refusal(PactBuilder builder, String description, String state) {
        builder.expectsToReceiveHttpInteraction(description, interaction -> interaction.state(state)
            .withRequest(request -> request.method("GET").path("/v1/events")
                .header("Accept", "text/event-stream").header("X-Client-Id", "deck_adapter"))
            .willRespondWith(response -> response.status(503)
                .header("Retry-After", new RegexpMatcher("\\d{1,6}", Long.toString(RETRY_AFTER.toSeconds())))));
    }
}
