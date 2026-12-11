package org.gregochr.home.admin.read;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.json.Fields;
import tools.jackson.databind.JsonNode;

/**
 * Reads {@code GET /v1/catalogue} of each service for the display names of its keys, as a tolerant reader: unknown
 * fields and lists are ignored, and an entry without a valid key is skipped. A list that is missing is an empty list,
 * so a service that adds or drops a list never breaks a page. The body must be a JSON object.
 */
public final class CatalogueReader {

    private static final List<String> SONOS_LISTS = List.of("rooms", "favourites");
    private static final List<String> HUE_LISTS = List.of("rooms", "zones", "scenes", "lights");

    private CatalogueReader() {
    }

    /**
     * Reads sonos-service's catalogue.
     *
     * @param root the parsed body
     * @return its rooms and favourites, or why there are none
     */
    public static Read<Catalogue> sonos(JsonNode root) {
        return read(root, SONOS_LISTS);
    }

    /**
     * Reads hue-service's catalogue.
     *
     * @param root the parsed body
     * @return its rooms, zones, scenes and lights, or why there are none
     */
    public static Read<Catalogue> hue(JsonNode root) {
        return read(root, HUE_LISTS);
    }

    private static Read<Catalogue> read(JsonNode root, List<String> lists) {
        if (!root.isObject()) {
            return new Read.Missing<>(Read.BAD_JSON);
        }
        List<CatalogueEntry> entries = new ArrayList<>();
        for (String kind : lists) {
            JsonNode list = root.path(kind);
            if (list.isArray()) {
                list.forEach(element -> entry(kind, element, entries));
            }
        }
        return new Read.Got<>(new Catalogue(entries));
    }

    private static void entry(String kind, JsonNode element, List<CatalogueEntry> entries) {
        String key = Fields.text(element, "key");
        if (key != null && ResourceKey.isValid(key)) {
            String name = Fields.text(element, "name");
            entries.add(new CatalogueEntry(kind, key, name == null ? "" : name));
        }
    }
}
