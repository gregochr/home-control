package org.gregochr.home.admin.view;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.admin.read.CommandsQuery;

/**
 * The filters of the Commands page (STEP-8, 8c) as links: a choice of service, a choice of status, and the client and
 * resource filters in force with the link that removes each. Every link keeps the other filters and drops the detail
 * panel; every value in one is one the query already holds, and {@link Links} encodes it.
 */
final class CommandFilters {

    private CommandFilters() {
    }

    /**
     * Builds the service choices.
     *
     * @param query what the page was asked for
     * @return all services, Hue and Sonos
     */
    static List<FilterLink> services(CommandsQuery query) {
        return List.of(choice("All services", "", query), choice("Hue", CommandsQuery.HUE, query),
            choice("Sonos", CommandsQuery.SONOS, query));
    }

    /**
     * Builds the status choices.
     *
     * @param query what the page was asked for
     * @return every status, after all of them
     */
    static List<FilterLink> statuses(CommandsQuery query) {
        List<FilterLink> links = new ArrayList<>();
        links.add(new FilterLink("All statuses", Links.commands(query.service(), "", query.client(),
            query.resource(), ""), query.status().isEmpty()));
        for (String status : CommandsQuery.STATUSES) {
            links.add(new FilterLink(status, Links.commands(query.service(), status, query.client(),
                query.resource(), ""), status.equals(query.status())));
        }
        return links;
    }

    /**
     * Builds the client and resource filters that are in force.
     *
     * @param query what the page was asked for
     * @return up to two, each with the link that removes it
     */
    static List<ActiveFilter> active(CommandsQuery query) {
        List<ActiveFilter> active = new ArrayList<>();
        if (!query.client().isEmpty()) {
            active.add(new ActiveFilter("client: " + query.client(),
                Links.commands(query.service(), query.status(), "", query.resource(), "")));
        }
        if (!query.resource().isEmpty()) {
            active.add(new ActiveFilter("resource: " + query.resource(),
                Links.commands(query.service(), query.status(), query.client(), "", "")));
        }
        return active;
    }

    private static FilterLink choice(String text, String service, CommandsQuery query) {
        return new FilterLink(text, Links.commands(service, query.status(), query.client(), query.resource(), ""),
            service.equals(query.service()));
    }
}
