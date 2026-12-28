package org.gregochr.home.admin.view;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.gregochr.home.admin.read.MusicCatalogue;
import org.gregochr.home.admin.read.MusicData;
import org.gregochr.home.admin.read.MusicEntry;
import org.gregochr.home.admin.read.MusicLibrary;
import org.gregochr.home.admin.read.MusicProblem;
import org.gregochr.home.admin.read.MusicQuery;
import org.gregochr.home.admin.read.MusicReader;
import org.gregochr.home.admin.read.MusicResult;
import org.gregochr.home.admin.read.MusicStation;
import org.gregochr.home.admin.read.Read;

/** Builds the search box's panel: every rule about what is said instead of results lives here. */
final class MusicSearchPanels {

    /** What is said when {@code music.country} is not set. */
    static final String NO_COUNTRY = "Nothing can be searched, a share link included: music.country is not set in "
        + "config.yaml (a two-letter store, such as gb). Set it and restart the music service.";

    private static final String NO_NAME = "No name (a share link has none)";

    private MusicSearchPanels() {
    }

    static MusicSearchPanel of(MusicQuery query, MusicData data, Set<String> taken) {
        String message = message(query, data);
        List<MusicResultRow> results = results(data, taken);
        boolean none = message.isEmpty() && query.searches() && results.isEmpty();
        return new MusicSearchPanel(query.term(), "album".equals(query.type()), "track".equals(query.type()),
            !message.isEmpty(), message, none, results);
    }

    private static String message(MusicQuery query, MusicData data) {
        if (data.catalogue() instanceof Read.Got<MusicCatalogue> got && !got.value().searchable()) {
            return NO_COUNTRY;
        }
        return switch (query.refusal()) {
            case BAD_PROVIDER -> "Only Apple Music can be searched.";
            case BAD_TYPE -> "Search for albums or for tracks.";
            case EMPTY_TERM -> "Type something to search for.";
            case BAD_TERM -> "A search is 1 to " + MusicQuery.MAX_TERM + " characters, with no control characters, "
                + "or an Apple Music share link.";
            case OTHER_SITE -> "This search was not run, because the request came from another website. Press Search "
                + "to run it.";
            case NONE -> failure(query, data);
        };
    }

    private static String failure(MusicQuery query, MusicData data) {
        return query.searches() && data.search() instanceof Read.Missing<List<MusicResult>> missing
            ? MusicWords.searchFailure(missing.why()) : "";
    }

    private static List<MusicResultRow> results(MusicData data, Set<String> taken) {
        if (!(data.search() instanceof Read.Got<List<MusicResult>> got)) {
            return List.of();
        }
        List<MusicResultRow> rows = new ArrayList<>();
        for (MusicResult result : got.value()) {
            String key = MusicKeys.suggest(result.name(), result.type(), taken);
            String yaml = MusicYaml.entry(key, result.name(), result.provider(), result.type(), result.id());
            rows.add(new MusicResultRow(result.name().isEmpty() ? NO_NAME : result.name(), result.artist(),
                !result.artist().isEmpty(), yaml));
        }
        return rows;
    }

    /** Every key the list is known to use: the served entries', and those the file is faulted for. */
    /** The lines to copy for each station; none suggests a key already in use or suggested above. */
    static List<MusicResultRow> stations(List<MusicStation> stations, Set<String> taken) {
        return stations.stream().map(station -> {
            String key = MusicKeys.suggest(station.name(), MusicReader.STATION_TYPE, taken);
            String yaml = MusicYaml.entry(key, station.name(), MusicReader.STATION_PROVIDER, MusicReader.STATION_TYPE,
                station.id());
            return new MusicResultRow(station.name().isEmpty() ? station.id() : station.name(), "", false, yaml);
        }).toList();
    }

    /** The keys already in use: those served and those a problem names. Suggestions are added to it. */
    static Set<String> taken(MusicData data) {
        Set<String> taken = new HashSet<>();
        if (data.catalogue() instanceof Read.Got<MusicCatalogue> got) {
            got.value().entries().stream().map(MusicEntry::key).forEach(taken::add);
        }
        if (data.library() instanceof Read.Got<MusicLibrary> got) {
            got.value().problems().stream().map(MusicProblem::key).filter(key -> !key.isEmpty()).forEach(taken::add);
        }
        return taken;
    }
}
