package org.gregochr.home.music.library;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

import org.gregochr.home.music.provider.MusicProvider;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.GoneState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Holds the served list and publishes it: the one class that reports to the platform. It takes each settled reading
 * of the file and decides what is served (docs/STEP-12B.md section 4):
 *
 * <ul>
 *   <li>a right file replaces the list, and the list is {@code ok};
 *   <li>a wrong file after a right one changes nothing: the last good list is served and is {@code stale};
 *   <li>until a right file has been read since the start, the list is {@code incomplete}: the right entries of the
 *       latest wrong file are served, with any entry already served that it lacks or has wrong, so a file that cannot
 *       be read or is not YAML leaves what was served. New entries are added only while there are at most
 *       {@value ListParser#MAX_ENTRIES}.
 * </ul>
 *
 * <p>An entry is reported {@code gone} only when a right file leaves it out. Publication follows the platform's order:
 * new resources are registered, then the live entries' states, then the catalogue, then the gone states and
 * {@code library/home}, then {@code catalogue-changed}.
 */
public final class LibraryService implements Consumer<FileRead> {

    static final Map<String, String> CATALOGUE_CHANGED = Map.of("name", "catalogue-changed");

    private static final Logger LOG = LoggerFactory.getLogger(LibraryService.class);

    private final List<CatalogueBody.CatalogueProvider> providers;
    private final DeviceReports reports;
    private final Map<ResourceKey, String> registered = new HashMap<>();
    private volatile Publication published = new Publication(List.of(), ListStatus.INCOMPLETE, List.of());
    private boolean everGood;
    /** The last publication that went out whole. */
    private Publication announced = published;
    /** Whether a publication stopped part way, so that the next reading publishes again whatever it says. */
    private boolean unfinished;
    private boolean catalogueOwed;

    /** What is served, read as one. */
    private record Publication(List<Entry> entries, ListStatus status, List<ListProblem> problems) {
    }

    /**
     * Creates the service. It serves nothing until {@link #start()} and the first settled reading.
     *
     * @param providers the sources of music
     * @param reports where registrations, reports and occurrences go
     */
    public LibraryService(List<MusicProvider> providers, DeviceReports reports) {
        this.providers = providers.stream()
            .map(provider -> new CatalogueBody.CatalogueProvider(provider.provider().label(),
                provider.types().stream().map(type -> type.label()).toList(),
                provider.searches().stream().map(type -> type.label()).toList()))
            .toList();
        this.reports = Objects.requireNonNull(reports, "reports");
    }

    /** Registers {@code library/home} and reports it, incomplete, before the file has been read. */
    public synchronized void start() {
        reports.register(LibraryKinds.HOME);
        reportHome(published);
    }

    /**
     * Takes a settled reading of the file.
     *
     * @param read the reading
     */
    @Override
    public synchronized void accept(FileRead read) {
        ParsedList parsed = read.failure() != null
            ? ParsedList.failed(ListProblem.file(read.failure())) : ListParser.parse(read.bytes());
        Publication next = next(published, parsed);
        if (unfinished || !next.equals(published)) {
            publish(next);
            log(announced, next);
            announced = next;
        }
        // Only once it is published, so that a reading that failed to publish has not counted as a good list.
        everGood |= parsed.right();
    }

    private Publication next(Publication before, ParsedList parsed) {
        if (parsed.right()) {
            return new Publication(parsed.entries(), ListStatus.OK, List.of());
        }
        if (everGood) {
            return new Publication(before.entries(), ListStatus.STALE, parsed.problems());
        }
        return new Publication(merged(before.entries(), parsed.entries()), ListStatus.INCOMPLETE, parsed.problems());
    }

    /** The latest file's right entries in its order, then what was served that it has not got: nothing is lost. */
    private static List<Entry> merged(List<Entry> served, List<Entry> latest) {
        Map<ResourceKey, Entry> kept = new LinkedHashMap<>();
        served.forEach(entry -> kept.put(entry.key(), entry));
        int room = ListParser.MAX_ENTRIES - served.size();
        List<Entry> merged = new ArrayList<>();
        for (Entry entry : latest) {
            if (kept.remove(entry.key()) != null) {
                merged.add(entry);
            } else if (room > 0) {
                merged.add(entry);
                room--;
            }
        }
        merged.addAll(kept.values());
        return merged;
    }

    /**
     * The catalogue of what is served.
     *
     * @return the body
     */
    public CatalogueBody catalogue() {
        return new CatalogueBody(published.entries().stream().map(LibraryService::catalogued).toList(), providers);
    }

    /**
     * Whether an entry is served now.
     *
     * @param key the key
     * @return the entry, or empty
     */
    public Optional<Entry> entry(ResourceKey key) {
        return published.entries().stream().filter(entry -> entry.key().equals(key)).findFirst();
    }

    private void publish(Publication next) {
        catalogueOwed |= !next.entries().equals(published.entries());
        unfinished = true;
        List<ResourceKey> live = new ArrayList<>();
        for (Entry entry : next.entries()) {
            ResourceId resource = LibraryKinds.entry(entry.key());
            if (!registered.containsKey(entry.key())) {
                reports.register(resource);
                registered.put(entry.key(), LibraryKinds.entryId(entry.key()));
            }
            reports.report(resource, state(entry));
            live.add(entry.key());
        }
        published = next;
        registered.forEach((key, id) -> {
            if (!live.contains(key)) {
                reports.report(LibraryKinds.entry(key), GoneState.of(id));
            }
        });
        reportHome(next);
        if (catalogueOwed) {
            reports.occurrence(LibraryKinds.HOME, CATALOGUE_CHANGED);
            catalogueOwed = false;
        }
        unfinished = false;
    }

    private void reportHome(Publication publication) {
        reports.report(LibraryKinds.HOME, new LibraryState(LibraryKinds.homeId(), true,
            publication.status().label(), publication.problems(), publication.entries().size()));
    }

    /** One line per change: a wrong file is never more than a warning, and its text is never logged. */
    private static void log(Publication before, Publication next) {
        if (next.status() == ListStatus.OK) {
            LOG.info("The list is ok entries={}", next.entries().size());
        } else if (!next.problems().equals(before.problems())) {
            // A status other than ok never changes without the problems changing.
            ListProblem first = next.problems().get(0);
            LOG.warn("The list file is wrong list={} problems={} first={} line={}", next.status().label(),
                next.problems().size(), first.reason(), first.line());
        }
    }

    private static EntryState state(Entry entry) {
        return new EntryState(LibraryKinds.entryId(entry.key()), true, entry.name(), ItemBody.of(entry.item()),
            entry.shuffle(), null, null);
    }

    private static CatalogueBody.CatalogueEntry catalogued(Entry entry) {
        return new CatalogueBody.CatalogueEntry(entry.key().value(), LibraryKinds.entryId(entry.key()), entry.name(),
            ItemBody.of(entry.item()), entry.shuffle(), null, null);
    }
}
