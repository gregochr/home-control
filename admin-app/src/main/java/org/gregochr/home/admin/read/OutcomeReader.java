package org.gregochr.home.admin.read;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.json.Fields;
import tools.jackson.databind.JsonNode;

/**
 * Reads {@code GET /v1/commands} and {@code GET /v1/commands/{id}} as a tolerant reader: unknown members are ignored,
 * a member that is missing or of another type is null for that outcome only, and an item of the list that is not an
 * object is skipped. The status is kept as given, so a status a service adds later still shows.
 */
public final class OutcomeReader {

    private OutcomeReader() {
    }

    /**
     * Reads a listing.
     *
     * @param root the parsed body
     * @return the outcomes in the service's order (newest first), or why there are none
     */
    public static Read<List<Outcome>> list(JsonNode root) {
        JsonNode commands = root.path("commands");
        if (!commands.isArray()) {
            return new Read.Missing<>(Read.BAD_JSON);
        }
        List<Outcome> outcomes = new ArrayList<>();
        for (JsonNode element : commands) {
            if (element.isObject()) {
                outcomes.add(outcome(element));
            }
        }
        return new Read.Got<>(List.copyOf(outcomes));
    }

    /**
     * Reads one outcome.
     *
     * @param root the parsed body
     * @return the outcome, or why there is none
     */
    public static Read<Outcome> one(JsonNode root) {
        return root.isObject() ? new Read.Got<>(outcome(root)) : new Read.Missing<>(Read.BAD_JSON);
    }

    private static Outcome outcome(JsonNode node) {
        JsonNode problem = node.path("problem");
        return new Outcome(Fields.text(node, "commandId"), Fields.text(node, "command"), Fields.text(node, "status"),
            Fields.text(node, "resource"), Fields.text(node, "clientId"), Fields.text(node, "enqueuedAt"),
            Fields.text(node, "startedAt"), Fields.text(node, "finishedAt"), Fields.text(node, "intoCommandId"),
            problem.isObject() ? problemOf(problem) : null);
    }

    private static OutcomeProblem problemOf(JsonNode problem) {
        return new OutcomeProblem(Fields.text(problem, "type"), Fields.text(problem, "title"),
            Fields.text(problem, "detail"), Fields.text(problem, "reason"), Fields.text(problem, "failedStep"));
    }
}
