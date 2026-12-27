package org.gregochr.home.admin.view;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.gregochr.home.admin.read.CommandsQuery;
import org.gregochr.home.admin.read.CommandsReads;
import org.gregochr.home.admin.read.Read;

/**
 * The Commands page's model (STEP-8 8c): the filters as links, one section for each service (Hue, then Sonos) with its
 * pending resources and its recent outcomes in its own order, the detail panel of one command, and the health cards.
 * Nothing is merged or ordered across services, and every time is the service's own text. Every field is non-null,
 * because the templates cannot take a null.
 *
 * @param frame the page frame
 * @param banners the reads that failed
 * @param serviceLinks the choice of service
 * @param statusLinks the choice of status
 * @param activeFilters the client and resource filters in force
 * @param details the detail panel, or nothing when no command was asked for
 * @param sections the service sections
 * @param cards the health cards
 */
public record CommandsPage(Frame frame, List<Banner> banners, List<FilterLink> serviceLinks,
        List<FilterLink> statusLinks, List<ActiveFilter> activeFilters, List<DetailPanel> details,
        List<CommandSection> sections, List<HealthCard> cards) {

    /**
     * Checks and copies the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public CommandsPage {
        Objects.requireNonNull(frame, "frame");
        banners = List.copyOf(banners);
        serviceLinks = List.copyOf(serviceLinks);
        statusLinks = List.copyOf(statusLinks);
        activeFilters = List.copyOf(activeFilters);
        details = List.copyOf(details);
        sections = List.copyOf(sections);
        cards = List.copyOf(cards);
    }

    /**
     * Builds the page from what was read.
     *
     * @param reads what each source gave
     * @param refreshSeconds the configured refresh in seconds, 0 for none
     * @return the page
     */
    public static CommandsPage of(CommandsReads reads, int refreshSeconds) {
        CommandsQuery query = reads.query();
        List<Dot> dots = Dots.of(reads.sonos().state(), reads.hue().state(), reads.deckConfigured(), reads.deck(),
            reads.music().health());
        return new CommandsPage(Frame.of("Commands", Links.COMMANDS_PATH, refreshSeconds, dots), banners(reads),
            CommandFilters.services(query), CommandFilters.statuses(query), CommandFilters.active(query),
            DetailPanels.of(reads), CommandSections.of(reads), HealthCards.of(reads));
    }

    /**
     * Gives the model the template renders: each part under the name the template uses for it.
     *
     * @return the model, in a fixed order
     */
    public Map<String, Object> model() {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("frame", frame);
        model.put("banners", banners);
        model.put("serviceLinks", serviceLinks);
        model.put("statusLinks", statusLinks);
        model.put("activeFilters", activeFilters);
        model.put("details", details);
        model.put("sections", sections);
        model.put("cards", cards);
        return model;
    }

    private static List<Banner> banners(CommandsReads reads) {
        List<Banner> banners = new ArrayList<>();
        if (reads.query().shows(CommandsQuery.HUE)) {
            banner(banners, "Hue commands", reads.hue().outcomes());
            banner(banners, "Hue state", reads.hue().state());
        }
        if (reads.query().shows(CommandsQuery.SONOS)) {
            banner(banners, "Sonos commands", reads.sonos().outcomes());
            banner(banners, "Sonos state", reads.sonos().state());
        }
        if (reads.music().health().configured()) {
            banner(banners, "Music list", reads.music().library());
        }
        return banners;
    }

    private static void banner(List<Banner> banners, String what, Read<?> read) {
        if (read instanceof Read.Missing<?> missing) {
            banners.add(new Banner(what + " could not be read (" + missing.why() + ")."));
        }
    }
}
