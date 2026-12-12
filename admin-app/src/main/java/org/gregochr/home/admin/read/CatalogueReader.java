package org.gregochr.home.admin.read;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.json.Fields;
import tools.jackson.databind.JsonNode;

/**
 * Reads {@code GET /v1/catalogue} of each service for the display names of its keys, how each key is held
 * ({@code pinned}), what is {@code unresolved} and the {@code households}, as a tolerant reader: unknown fields and
 * lists are ignored, and an entry without a valid key is skipped. A list that is missing is an empty list, so a
 * service that adds or drops a list never breaks a page. A hashed id (or a favourite's art id) that is not 16
 * lower-case hex characters, and a key that is not a valid key, read as empty text, so nothing that is not one
 * reaches a page's YAML. The body must be a JSON object.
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
     * @return its rooms and favourites, what is unresolved and its households, or why there are none
     */
    public static Read<Catalogue> sonos(JsonNode root) {
        return read(root, SONOS_LISTS);
    }

    /**
     * Reads hue-service's catalogue.
     *
     * @param root the parsed body
     * @return its rooms, zones, scenes and lights and what is unresolved, or why there are none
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
        return new Read.Got<>(new Catalogue(entries, unresolved(root.path("unresolved")),
            households(root.path("households"))));
    }

    private static void entry(String kind, JsonNode element, List<CatalogueEntry> entries) {
        String key = Fields.text(element, "key");
        if (Checks.key(key)) {
            String name = Fields.text(element, "name");
            entries.add(new CatalogueEntry(kind, key, text(name), validId(element), Fields.bool(element, "pinned"),
                text(Fields.text(element, "type")), Fields.bool(element, "playable"),
                validId(element, "art"), text(Fields.text(element, "group")), Fields.decimal(element, "level")));
        }
    }

    private static List<Unresolved> unresolved(JsonNode list) {
        List<Unresolved> found = new ArrayList<>();
        if (list.isArray()) {
            list.forEach(element -> {
                String kind = Fields.text(element, "kind");
                String reason = Fields.text(element, "reason");
                String key = Fields.text(element, "key");
                if (kind != null && reason != null) {
                    found.add(new Unresolved(kind, validId(element), reason,
                        Checks.key(key) ? key : ""));
                }
            });
        }
        return found;
    }

    private static List<Household> households(JsonNode list) {
        List<Household> found = new ArrayList<>();
        if (list.isArray()) {
            list.forEach(element -> {
                String id = validId(element);
                if (!id.isEmpty()) {
                    found.add(new Household(id, Fields.integer(element, "players"), Fields.isTrue(element, "chosen")));
                }
            });
        }
        return found;
    }

    private static String validId(JsonNode element) {
        return validId(element, "id");
    }

    private static String validId(JsonNode element, String field) {
        String id = Fields.text(element, field);
        return Checks.id(id) ? id : "";
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }
}
