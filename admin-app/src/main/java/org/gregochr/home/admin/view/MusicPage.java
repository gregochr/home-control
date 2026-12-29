package org.gregochr.home.admin.view;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.gregochr.home.admin.read.MusicCatalogue;
import org.gregochr.home.admin.read.MusicData;
import org.gregochr.home.admin.read.MusicEntry;
import org.gregochr.home.admin.read.MusicLibrary;
import org.gregochr.home.admin.read.MusicPageReads;
import org.gregochr.home.admin.read.MusicProblem;
import org.gregochr.home.admin.read.MusicStation;
import org.gregochr.home.admin.read.Read;

/**
 * The Music page's model (STEP-12B section 5): the owner's list and how it stands, what is wrong with the file, and the
 * search box with its results as lines to copy into {@code music.yaml}. There are no pictures (ADR-0042). Every field
 * is non-null.
 *
 * @param frame the page frame
 * @param banners the reads that failed
 * @param configured whether {@code admin.music-url} is set
 * @param statusRead whether the list's status was read
 * @param statusName the status
 * @param statusTone its colour
 * @param statusText what it means
 * @param hasProblems whether the file has problems
 * @param problems them
 * @param listRead whether the list was read
 * @param listEmpty whether it was read and has nothing in it
 * @param entries its entries, in the order of the file
 * @param panel the search box
 */
public record MusicPage(Frame frame, List<Banner> banners, boolean configured, boolean statusRead, String statusName,
        String statusTone, String statusText, boolean hasProblems, List<MusicProblemRow> problems, boolean listRead,
        boolean listEmpty, List<MusicEntryRow> entries, boolean noStations, List<MusicResultRow> stations,
        MusicSearchPanel panel) {

    private static final String NONE = "-";

    /**
     * Checks and copies the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public MusicPage {
        Objects.requireNonNull(frame, "frame");
        banners = List.copyOf(banners);
        Objects.requireNonNull(statusName, "statusName");
        Objects.requireNonNull(statusTone, "statusTone");
        Objects.requireNonNull(statusText, "statusText");
        problems = List.copyOf(problems);
        entries = List.copyOf(entries);
        stations = List.copyOf(stations);
        Objects.requireNonNull(panel, "panel");
    }

    /**
     * Builds the page from what was read.
     *
     * @param reads what each source gave
     * @return the page, which does not refresh itself so that lines being copied are never lost
     */
    public static MusicPage of(MusicPageReads reads) {
        boolean configured = reads.music().configured();
        MusicData data = reads.data();
        List<Banner> banners = new ArrayList<>();
        if (configured) {
            banner(banners, "Music list status", data.library());
            banner(banners, "Music list", data.catalogue());
            banner(banners, "Stations from sonos-service", data.stations());
        }
        List<Dot> dots = Dots.of(reads.sonosState(), reads.hueState(), reads.deckConfigured(), reads.deck(),
            reads.music());
        String list = data.library() instanceof Read.Got<MusicLibrary> got ? got.value().list() : "";
        List<MusicProblemRow> problems = data.library() instanceof Read.Got<MusicLibrary> got
            ? got.value().problems().stream().map(MusicPage::problem).toList() : List.of();
        List<MusicEntryRow> entries = data.catalogue() instanceof Read.Got<MusicCatalogue> got
            ? got.value().entries().stream().map(MusicPage::row).toList() : List.of();
        boolean listRead = data.catalogue() instanceof Read.Got<MusicCatalogue>;
        Set<String> taken = MusicSearchPanels.taken(data);
        // The search's results take their keys first, so that a station added to the page changes none of them.
        MusicSearchPanel panel = MusicSearchPanels.of(reads.query(), data, taken);
        List<MusicResultRow> stations = data.stations() instanceof Read.Got<List<MusicStation>> got
            ? MusicSearchPanels.stations(got.value(), taken) : List.of();
        boolean noStations = data.stations() instanceof Read.Got<List<MusicStation>> && stations.isEmpty();
        return new MusicPage(Frame.of("Music", Links.MUSIC_PATH, 0, dots), banners, configured,
            data.library() instanceof Read.Got<MusicLibrary>, MusicWords.statusName(list),
            MusicWords.statusTone(list).css(), MusicWords.statusText(list), !problems.isEmpty(), problems, listRead,
            listRead && entries.isEmpty(), entries, noStations, stations, panel);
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
        model.put("configured", configured);
        model.put("statusRead", statusRead);
        model.put("statusName", statusName);
        model.put("statusTone", statusTone);
        model.put("statusText", statusText);
        model.put("hasProblems", hasProblems);
        model.put("problems", problems);
        model.put("listRead", listRead);
        model.put("listEmpty", listEmpty);
        model.put("entries", entries);
        model.put("noStations", noStations);
        model.put("hasStations", !stations.isEmpty());
        model.put("stations", stations);
        model.put("panel", panel);
        return model;
    }

    private static void banner(List<Banner> banners, String what, Read<?> read) {
        if (read instanceof Read.Missing<?> missing) {
            banners.add(new Banner(what + " could not be read (" + missing.why() + ")."));
        }
    }

    private static MusicProblemRow problem(MusicProblem problem) {
        String where = problem.line() > 0 ? "Line " + problem.line() : "The file";
        return new MusicProblemRow(where, problem.key(), MusicWords.reason(problem.reason()));
    }

    private static MusicEntryRow row(MusicEntry entry) {
        String shuffle = entry.shuffle() == null ? NONE : entry.shuffle() ? "Yes" : "No";
        String kind = entry.provider() + " / " + entry.type();
        return new MusicEntryRow(entry.name(), entry.key(), kind, entry.id(), shuffle,
            entry.artist().isEmpty() ? NONE : entry.artist());
    }
}
