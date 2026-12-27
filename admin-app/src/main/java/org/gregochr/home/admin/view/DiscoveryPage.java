package org.gregochr.home.admin.view;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.gregochr.home.admin.read.Catalogue;
import org.gregochr.home.admin.read.CatalogueEntry;
import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.Read;

/**
 * The Discovery and keys page's model (STEP-8 8b): how each key of each service is held, what has no key and why,
 * and the YAML that pins keys. Everything comes from the two catalogues, so the table and its counts are one
 * response each; the status resources are never read for {@code unresolved}. The sidebar's dots come from the same
 * reads as the Devices page's. Every field is non-null.
 *
 * @param frame the page frame; the page does not reload itself, so a selection being copied is never lost
 * @param banners the catalogues that could not be read
 * @param stats the counts: pinned, derived and unresolved
 * @param sections one section for each catalogue that was read
 */
public record DiscoveryPage(Frame frame, List<Banner> banners, List<Stat> stats, List<DiscoverySection> sections) {

    private static final String NONE = "-";

    /**
     * Checks and copies the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public DiscoveryPage {
        Objects.requireNonNull(frame, "frame");
        banners = List.copyOf(banners);
        stats = List.copyOf(stats);
        sections = List.copyOf(sections);
    }

    /**
     * Builds the page from what was read.
     *
     * @param reads what each source gave; only the catalogues and what the dots need are used
     * @return the page
     */
    public static DiscoveryPage of(DevicesReads reads) {
        List<Banner> banners = new ArrayList<>();
        List<DiscoverySection> sections = new ArrayList<>();
        List<Catalogue> catalogues = new ArrayList<>();
        read(DiscoverySections.Service.SONOS, reads.sonosCatalogue(), banners, sections, catalogues);
        read(DiscoverySections.Service.HUE, reads.hueCatalogue(), banners, sections, catalogues);
        List<Dot> dots = Dots.of(reads.sonosState(), reads.hueState(), reads.deckConfigured(), reads.deck(),
            reads.music());
        return new DiscoveryPage(Frame.of("Discovery", "discovery", 0, dots), banners, stats(catalogues), sections);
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
        model.put("stats", stats);
        model.put("services", sections);
        return model;
    }

    private static void read(DiscoverySections.Service service, Read<Catalogue> read, List<Banner> banners,
            List<DiscoverySection> sections, List<Catalogue> catalogues) {
        switch (read) {
            case Read.Got<Catalogue> got -> {
                sections.add(DiscoverySections.of(service, got.value()));
                catalogues.add(got.value());
            }
            case Read.Missing<Catalogue> missing -> banners.add(new Banner(service.title()
                + " catalogue could not be read (" + missing.why() + ")."));
        }
    }

    private static List<Stat> stats(List<Catalogue> catalogues) {
        if (catalogues.isEmpty()) {
            return List.of(new Stat("Pinned", NONE), new Stat("Derived", NONE), new Stat("Unresolved", NONE));
        }
        return List.of(new Stat("Pinned", Long.toString(count(catalogues, Boolean.TRUE))),
            new Stat("Derived", Long.toString(count(catalogues, Boolean.FALSE))),
            new Stat("Unresolved", Long.toString(catalogues.stream().mapToLong(c -> c.unresolved().size()).sum())));
    }

    private static long count(List<Catalogue> catalogues, Boolean pinned) {
        return catalogues.stream().flatMap(catalogue -> catalogue.entries().stream())
            .map(CatalogueEntry::pinned).filter(pinned::equals).count();
    }
}
