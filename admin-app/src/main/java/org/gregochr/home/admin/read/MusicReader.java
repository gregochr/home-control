package org.gregochr.home.admin.read;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.gregochr.home.platform.core.json.Fields;
import tools.jackson.databind.JsonNode;

/**
 * Reads what the admin app uses of music-service ({@code /v1/state}, {@code /v1/catalogue}, {@code /v1/search}), as a
 * tolerant reader: unknown fields are ignored, a text that is missing is empty, and an entry without a valid key or an
 * answer without an item is skipped. Text is cleaned and bounded by {@link Fields}.
 */
public final class MusicReader {

    /** The provider of a station sonos-service plays by number. */
    public static final String STATION_PROVIDER = "global-player";
    /** Its type. */
    public static final String STATION_TYPE = "station";

    private static final Pattern STATION_ID = Pattern.compile("global_svc_[0-9]{1,6}");

    private MusicReader() {
    }

    /**
     * Reads how the list stands.
     *
     * @param root the parsed body of {@code GET /v1/state}
     * @return the status, or why there is none; unknown when the state has no {@code library/home}
     */
    public static Read<MusicLibrary> library(JsonNode root) {
        JsonNode resources = root.path("resources");
        if (!resources.isObject()) {
            return new Read.Missing<>(Read.BAD_JSON);
        }
        JsonNode reported = resources.path("library/home").path("reported");
        List<MusicProblem> problems = new ArrayList<>();
        for (JsonNode problem : arrayOf(reported, "problems")) {
            Integer line = Fields.integer(problem, "line");
            String key = Fields.text(problem, "key");
            problems.add(new MusicProblem(line == null ? 0 : line, Checks.key(key) ? key : "",
                text(problem, "reason")));
        }
        return new Read.Got<>(new MusicLibrary(text(reported, "list"), problems));
    }

    /**
     * Reads the list and what can be searched.
     *
     * @param root the parsed body of {@code GET /v1/catalogue}
     * @return the catalogue, or why there is none
     */
    public static Read<MusicCatalogue> catalogue(JsonNode root) {
        if (!root.isObject()) {
            return new Read.Missing<>(Read.BAD_JSON);
        }
        List<MusicEntry> entries = new ArrayList<>();
        for (JsonNode element : arrayOf(root, "entries")) {
            String key = Fields.text(element, "key");
            if (Checks.key(key)) {
                JsonNode item = element.path("item");
                entries.add(new MusicEntry(key, text(element, "name"), text(item, "provider"), text(item, "type"),
                    text(item, "id"), Fields.bool(element, "shuffle"), text(element, "artist")));
            }
        }
        return new Read.Got<>(new MusicCatalogue(entries, searchable(root)));
    }

    /**
     * Reads the answer of a search.
     *
     * @param root the parsed body of {@code GET /v1/search}
     * @return the answers, or why there are none
     */
    public static Read<List<MusicResult>> search(JsonNode root) {
        if (!root.path("results").isArray()) {
            return new Read.Missing<>(Read.BAD_JSON);
        }
        List<MusicResult> results = new ArrayList<>();
        for (JsonNode element : arrayOf(root, "results")) {
            JsonNode item = element.path("item");
            String provider = text(item, "provider");
            String type = text(item, "type");
            String id = text(item, "id");
            if (!provider.isEmpty() && !type.isEmpty() && !id.isEmpty()) {
                results.add(new MusicResult(provider, type, id, text(element, "name"), text(element, "artist")));
            }
        }
        return new Read.Got<>(List.copyOf(results));
    }

    /**
     * Reads the stations from sonos-service's {@code GET /v1/catalogue}: each favourite that names one, once.
     *
     * @param root the body
     * @return the stations
     */
    public static Read<List<MusicStation>> stations(JsonNode root) {
        if (!root.path("favourites").isArray()) {
            return new Read.Missing<>(Read.BAD_JSON);
        }
        Map<String, MusicStation> stations = new LinkedHashMap<>();
        for (JsonNode favourite : arrayOf(root, "favourites")) {
            JsonNode item = favourite.path("item");
            String id = text(item, "id");
            if (STATION_PROVIDER.equals(text(item, "provider")) && STATION_TYPE.equals(text(item, "type"))
                    && STATION_ID.matcher(id).matches()) {
                stations.putIfAbsent(id, new MusicStation(id, text(favourite, "name")));
            }
        }
        return new Read.Got<>(List.copyOf(stations.values()));
    }

    private static boolean searchable(JsonNode root) {
        for (JsonNode provider : arrayOf(root, "providers")) {
            if (MusicQuery.PROVIDER.equals(Fields.text(provider, "provider"))) {
                JsonNode search = provider.path("search");
                return !search.isArray() || !search.isEmpty();
            }
        }
        return true;
    }

    private static List<JsonNode> arrayOf(JsonNode parent, String name) {
        List<JsonNode> elements = new ArrayList<>();
        JsonNode array = parent.path(name);
        if (array.isArray()) {
            array.forEach(elements::add);
        }
        return elements;
    }

    private static String text(JsonNode parent, String name) {
        String value = Fields.text(parent, name);
        return value == null ? "" : value;
    }
}
