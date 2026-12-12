package org.gregochr.home.admin.view;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.Outcome;
import org.gregochr.home.admin.read.OutcomeProblem;
import org.gregochr.home.admin.read.Read;

/**
 * The detail panel of one command (STEP-8, 8c), from {@code GET /v1/commands/{id}}. The API keeps no history of a
 * command's steps, so the panel is as rich as the outcome: the status, the three times as the service gave them, the
 * command it was merged or superseded into, the problem and the client.
 */
final class DetailPanels {

    private static final String NOT_FOUND = "not found: outcomes are kept for 10 minutes";

    private DetailPanels() {
    }

    /**
     * Builds the panel the query asks for.
     *
     * @param reads what was read
     * @return one panel, or none when the query has no id
     */
    static List<DetailPanel> of(CommandsReads reads) {
        CommandsQuery query = reads.query();
        if (!query.hasId()) {
            return List.of();
        }
        String title = (CommandsQuery.HUE.equals(query.service()) ? "Hue" : "Sonos") + " command";
        String close = Links.commands(query.service(), query.status(), query.client(), query.resource(), "");
        return switch (reads.detail()) {
            case Read.Got<Outcome> got -> List.of(new DetailPanel(title, "", facts(query, got.value()), close));
            case Read.Missing<Outcome> missing -> List.of(new DetailPanel(title, message(missing.why()), List.of(),
                close));
        };
    }

    private static String message(String why) {
        return Read.statusWhy(404).equals(why) ? NOT_FOUND : "could not be read (" + why + ")";
    }

    private static List<Fact> facts(CommandsQuery query, Outcome outcome) {
        List<Fact> facts = new ArrayList<>();
        facts.add(Fact.of("Command id", query.id()));
        if (outcome.status() != null) {
            facts.add(Fact.of("Status", outcome.status(), StatusTone.of(outcome.status())));
        }
        add(facts, "Command", outcome.command());
        add(facts, "Resource", outcome.resource());
        add(facts, "Client", outcome.clientId());
        add(facts, "Enqueued at", outcome.enqueuedAt());
        add(facts, "Started at", outcome.startedAt());
        add(facts, "Finished at", outcome.finishedAt());
        if (outcome.intoCommandId() != null) {
            facts.add(into(query, outcome));
        }
        if (outcome.problem() != null) {
            problem(facts, outcome.problem());
        }
        return facts;
    }

    /** The link to the command that carries the effect of a merged or superseded one. */
    private static Fact into(CommandsQuery query, Outcome outcome) {
        String label = switch (String.valueOf(outcome.status())) {
            case "merged" -> "Merged into";
            case "superseded" -> "Superseded by";
            default -> "Into command";
        };
        String into = outcome.intoCommandId();
        if (!CommandsQuery.isCommandId(into)) {
            return Fact.of(label, into);
        }
        return Fact.link(label, into, Links.commands(query.service(), query.status(), query.client(),
            query.resource(), into));
    }

    private static void problem(List<Fact> facts, OutcomeProblem problem) {
        add(facts, "Problem type", problem.type());
        add(facts, "Problem title", problem.title());
        add(facts, "Problem detail", problem.detail());
        add(facts, "Reason", problem.reason());
        add(facts, "Failed step", problem.failedStep());
    }

    private static void add(List<Fact> facts, String label, String value) {
        if (value != null) {
            facts.add(Fact.of(label, value));
        }
    }
}
