package org.gregochr.home.admin.view;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.admin.read.Catalogue;
import org.gregochr.home.admin.read.CatalogueEntry;
import org.gregochr.home.admin.read.Household;
import org.gregochr.home.admin.read.Unresolved;

/** Builds one service's part of the Discovery page from its catalogue. */
final class DiscoverySections {

    /** The two services, with the kinds of key each has and where its pins go in {@code config.yaml}. */
    enum Service {
        /** sonos-service. */
        SONOS("sonos-discovery", "Sonos", "sonos", List.of("rooms", "favourites")),
        /** hue-service. */
        HUE("hue-discovery", "Hue", "hue", List.of("rooms", "zones", "scenes", "lights"));

        private final String id;
        private final String title;
        private final String config;
        private final List<String> kinds;

        Service(String id, String title, String config, List<String> kinds) {
            this.id = id;
            this.title = title;
            this.config = config;
            this.kinds = kinds;
        }

        String title() {
            return title;
        }
    }

    /** How a key that has an entry is held. */
    private enum How {
        PINNED("Pinned", Tone.GOOD, "Held by a pin on its id, so a rename keeps it."),
        DERIVED("Derived", Tone.OFF, "Made from its name, so a rename changes it."),
        UNKNOWN("Unknown", Tone.WARN, "The service did not say how this key is held.");

        private final String label;
        private final Tone tone;
        private final String why;

        How(String label, Tone tone, String why) {
            this.label = label;
            this.tone = tone;
            this.why = why;
        }

        static How of(Boolean pinned) {
            if (pinned == null) {
                return UNKNOWN;
            }
            return pinned ? PINNED : DERIVED;
        }
    }

    private static final String HOUSEHOLD = "household";
    private static final String NONE = "none";
    private static final List<String> SETTINGS = List.of(HOUSEHOLD, "max-volume-per-room", "default-coordinator");
    private static final String NOT_GIVEN = "-";
    private static final String UNRESOLVED = "Unresolved";

    private DiscoverySections() {
    }

    /**
     * Builds a service's section.
     *
     * @param service the service
     * @param catalogue what its catalogue said
     * @return the section
     */
    static DiscoverySection of(Service service, Catalogue catalogue) {
        List<DiscoveryRow> rows = new ArrayList<>();
        catalogue.entries().forEach(entry -> rows.add(entryRow(service, entry)));
        catalogue.unresolved().forEach(unresolved -> rows.add(unresolvedRow(service, unresolved)));
        PinYaml.Block block = PinYaml.block(groups(service, catalogue));
        List<Unresolved> unseen = catalogue.unresolved().stream()
            .filter(unresolved -> isHiddenFromBlock(service, unresolved))
            .toList();
        boolean staleHousehold = catalogue.unresolved().stream().anyMatch(unresolved ->
            HOUSEHOLD.equals(unresolved.kind()) && Reasons.isUnmatchedPin(unresolved.reason()));
        boolean choice = catalogue.households().size() > 1 || staleHousehold;
        List<HouseholdLine> households = choice
            ? catalogue.households().stream().map(DiscoverySections::household).toList() : List.of();
        return new DiscoverySection(service.id, service.title, service.config, rows, !rows.isEmpty(),
            block.text(), block.dropped() + unseen.size() > 0, leftOutNote(block.dropped(), unseen),
            !households.isEmpty(),
            staleHousehold ? "The household in the configuration was not found" : "Several households were found",
            households);
    }

    /**
     * Says whether an unresolved entry may hide a pin the block does not write. Settings (a household, a maximum
     * volume, the default coordinator) are not {@code pins:} entries, so replacing the block never removes them.
     */
    private static boolean isHiddenFromBlock(Service service, Unresolved unresolved) {
        if (SETTINGS.contains(unresolved.kind())) {
            return false;
        }
        return !service.kinds.contains(unresolved.kind()) || !Reasons.inBlock(unresolved.reason());
    }

    /**
     * Says what the block leaves out. Entries whose key or id cannot be written are counted by the block. An entry
     * of a pinned kind that the service lists as unresolved for a reason the block does not write (a scene whose
     * group has no key is one: the service drops that scene's pin before it resolves keys) may hide a pin this page
     * cannot see, so each is named, and the owner is told to keep any such line by hand.
     */
    private static String leftOutNote(int dropped, List<Unresolved> unseen) {
        StringBuilder note = new StringBuilder();
        if (dropped > 0) {
            note.append(dropped).append(dropped == 1 ? " entry was" : " entries were")
                .append(" left out of this block: a key or an id the service gave is not one a pin can use. Any pin ")
                .append("you already have for ").append(dropped == 1 ? "it" : "them")
                .append(" is not in this block: keep it by hand.");
        }
        if (!unseen.isEmpty()) {
            note.append(note.isEmpty() ? "" : " ").append(unseen.size())
                .append(unseen.size() == 1 ? " entry was" : " entries were")
                .append(" left out of this block, because the service gave no key for ")
                .append(unseen.size() == 1 ? "it:" : "them:");
            unseen.forEach(unresolved -> note.append(' ').append(unresolved.kind()).append(' ')
                .append(unresolved.id().isEmpty() ? NONE : unresolved.id()).append(" (").append(unresolved.reason())
                .append("): if config.yaml pins this one, keep that line by hand; this page cannot see its key."));
        }
        return note.toString();
    }

    private static List<PinYaml.Group> groups(Service service, Catalogue catalogue) {
        List<PinYaml.Group> groups = new ArrayList<>();
        for (String kind : service.kinds) {
            List<PinYaml.Pin> pins = catalogue.entries().stream().filter(entry -> entry.kind().equals(kind))
                .map(entry -> new PinYaml.Pin(entry.key(), entry.id(), entry.name())).toList();
            List<PinYaml.Pin> unmatched = catalogue.unresolved().stream()
                .filter(unresolved -> unresolved.kind().equals(kind) && Reasons.isUnmatchedPin(unresolved.reason()))
                .map(unresolved -> new PinYaml.Pin(unresolved.key(), unresolved.id(), "")).toList();
            List<String> unkeyed = catalogue.unresolved().stream()
                .filter(unresolved -> unresolved.kind().equals(kind) && Reasons.needsAKey(unresolved.reason()))
                .map(Unresolved::id).toList();
            groups.add(new PinYaml.Group(kind, pins, unmatched, unkeyed));
        }
        return groups;
    }

    private static DiscoveryRow entryRow(Service service, CatalogueEntry entry) {
        String line = PinYaml.line(entry.key(), entry.id());
        How how = How.of(entry.pinned());
        return new DiscoveryRow(entry.kind(), entry.name().isEmpty() ? NOT_GIVEN : entry.name(), entry.key(),
            entry.id().isEmpty() ? NONE : entry.id(), how.label, how.tone.css(), how.why, "", true, false,
            line.isEmpty() ? "" : path(service, entry.kind()), line, !line.isEmpty());
    }

    private static DiscoveryRow unresolvedRow(Service service, Unresolved unresolved) {
        Reasons.Words words = Reasons.of(unresolved.kind(), unresolved.reason());
        boolean known = service.kinds.contains(unresolved.kind());
        String line = known && Reasons.needsAKey(unresolved.reason()) ? PinYaml.chooseLine(unresolved.id()) : "";
        return new DiscoveryRow(unresolved.kind(), NOT_GIVEN, unresolved.key().isEmpty() ? NONE : unresolved.key(),
            unresolved.id().isEmpty() ? NONE : unresolved.id(), UNRESOLVED, Tone.BAD.css(), words.why(),
            words.fix(), !words.why().isEmpty(), !words.fix().isEmpty(), line.isEmpty() ? "" : path(service,
                unresolved.kind()), line, !line.isEmpty());
    }

    private static String path(Service service, String kind) {
        return service.config + ".pins." + kind;
    }

    private static HouseholdLine household(Household household) {
        String players = household.players() == null ? "" : ", players: " + household.players();
        String followed = household.chosen() ? ", followed now" : "";
        return new HouseholdLine(household.id() + players + followed, PinYaml.householdLine(household.id()));
    }
}
