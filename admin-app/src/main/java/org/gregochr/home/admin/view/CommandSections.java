package org.gregochr.home.admin.view;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.HueGroup;
import org.gregochr.home.admin.read.HueState;
import org.gregochr.home.admin.read.Outcome;
import org.gregochr.home.admin.read.OutcomeProblem;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.SonosRoom;
import org.gregochr.home.admin.read.SonosState;

/**
 * The service sections of the Commands page (STEP-8, 8c). Each service has its own section, Hue first, with its
 * outcomes in the order the service gave them (newest recorded first). Nothing is merged or sorted across services,
 * and no time is parsed: a time is the service's own text. The status filter applies to the outcomes the service
 * listed (its newest 200), and the page says so.
 */
final class CommandSections {

    private static final String PROBLEM_PREFIX = "urn:home-control:problem:";
    private static final String NONE = "-";
    private static final int LIST_LIMIT = 200;

    /** A resource with a command in flight. */
    private record Pending(String resource, String commandId) {
    }

    private CommandSections() {
    }

    /**
     * Builds the sections the query asks for.
     *
     * @param reads what was read
     * @return Hue's section and then Sonos's, leaving out a service the query did not choose
     */
    static List<CommandSection> of(CommandsReads reads) {
        CommandsQuery query = reads.query();
        List<CommandSection> sections = new ArrayList<>();
        if (query.shows(CommandsQuery.HUE)) {
            sections.add(section(query, CommandsQuery.HUE, "Hue", reads.hue().outcomes(),
                huePending(reads.hue().state())));
        }
        if (query.shows(CommandsQuery.SONOS)) {
            sections.add(section(query, CommandsQuery.SONOS, "Sonos", reads.sonos().outcomes(),
                sonosPending(reads.sonos().state())));
        }
        return sections;
    }

    private static CommandSection section(CommandsQuery query, String service, String title,
            Read<List<Outcome>> read, List<Pending> pending) {
        List<Outcome> outcomes = read instanceof Read.Got<List<Outcome>> got ? got.value() : List.of();
        List<CommandRow> rows = outcomes.stream()
            .filter(outcome -> query.status().isEmpty() || query.status().equals(outcome.status()))
            .map(outcome -> row(query, service, outcome)).toList();
        return new CommandSection(service + "-commands", title, note(query, rows.size(), outcomes.size()),
            pendingRows(query, service, outcomes, pending), rows);
    }

    private static String note(CommandsQuery query, int shown, int listed) {
        String cap = listed >= LIST_LIMIT ? " The service's list was cut at " + LIST_LIMIT + "." : "";
        String pending = query.status().isEmpty() && query.client().isEmpty() ? ""
            : " Pending commands are not listed under a status or client filter.";
        if (query.status().isEmpty()) {
            return "Showing " + shown + " recent outcomes, newest recorded first." + cap + pending;
        }
        return "Showing " + shown + " " + query.status() + " outcomes in the newest " + LIST_LIMIT
            + " listed, newest first." + cap + pending;
    }

    private static CommandRow row(CommandsQuery query, String service, Outcome outcome) {
        String status = orNone(outcome.status());
        return new CommandRow(orNone(outcome.finishedAt()), clientCell(query, outcome.clientId()),
            resourceCell(query, outcome.resource()), orNone(outcome.command()), status,
            StatusTone.of(status).css(), problemText(outcome.problem()),
            detailCell(query, service, outcome.commandId()));
    }

    private static Cell clientCell(CommandsQuery query, String client) {
        if (!CommandsQuery.isClient(client)) {
            return Cell.plain(orNone(client));
        }
        return Cell.link(client, Links.commands(query.service(), query.status(), client, query.resource(), ""));
    }

    private static Cell resourceCell(CommandsQuery query, String resource) {
        if (!CommandsQuery.isResource(resource)) {
            return Cell.plain(orNone(resource));
        }
        return Cell.link(resource, Links.commands(query.service(), query.status(), query.client(), resource, ""));
    }

    private static Cell detailCell(CommandsQuery query, String service, String commandId) {
        if (!CommandsQuery.isCommandId(commandId)) {
            return Cell.plain(NONE);
        }
        return Cell.link("details", Links.commands(service, query.status(), query.client(), query.resource(),
            commandId));
    }

    /** The problem's type without the shared prefix, and its reason in brackets; empty when there is no problem. */
    private static String problemText(OutcomeProblem problem) {
        if (problem == null) {
            return "";
        }
        String reason = problem.reason() == null ? "" : "(" + problem.reason() + ")";
        return (shortType(problem.type()) + " " + reason).strip();
    }

    /** A problem type without the prefix every type of this project shares; any other text as given. */
    private static String shortType(String type) {
        if (type == null) {
            return "";
        }
        return type.startsWith(PROBLEM_PREFIX) ? type.substring(PROBLEM_PREFIX.length()) : type;
    }

    /**
     * The resources whose state has a command in flight, less those already in the outcomes (the two reads are not
     * one snapshot). A pending command's client is not known, and it has no final status, so a client or status
     * filter lists none; a resource filter lists only that resource.
     */
    private static List<PendingRow> pendingRows(CommandsQuery query, String service, List<Outcome> outcomes,
            List<Pending> pending) {
        if (!query.status().isEmpty() || !query.client().isEmpty()) {
            return List.of();
        }
        return pending.stream()
            .filter(each -> query.resource().isEmpty() || query.resource().equals(each.resource()))
            .filter(each -> outcomes.stream().noneMatch(outcome -> each.commandId().equals(outcome.commandId())))
            .map(each -> new PendingRow(each.resource(), pendingCell(query, service, each.commandId())))
            .toList();
    }

    private static Cell pendingCell(CommandsQuery query, String service, String commandId) {
        if (!CommandsQuery.isCommandId(commandId)) {
            return Cell.plain(commandId);
        }
        return Cell.link(commandId, Links.commands(service, query.status(), query.client(), query.resource(),
            commandId));
    }

    private static List<Pending> sonosPending(Read<SonosState> read) {
        List<Pending> pending = new ArrayList<>();
        if (read instanceof Read.Got<SonosState> got) {
            for (SonosRoom room : got.value().rooms()) {
                add(pending, "rooms/" + room.key(), room.pendingCommandId());
            }
            add(pending, "household/home", got.value().home().pendingCommandId());
        }
        return pending;
    }

    private static List<Pending> huePending(Read<HueState> read) {
        List<Pending> pending = new ArrayList<>();
        if (read instanceof Read.Got<HueState> got) {
            for (HueGroup group : got.value().groups()) {
                add(pending, group.kind() + "/" + group.key(), group.pendingCommandId());
            }
            add(pending, "bridge/home", got.value().home().pendingCommandId());
        }
        return pending;
    }

    private static void add(List<Pending> pending, String resource, String commandId) {
        if (commandId != null) {
            pending.add(new Pending(resource, commandId));
        }
    }

    private static String orNone(String text) {
        return text == null ? NONE : text;
    }
}
