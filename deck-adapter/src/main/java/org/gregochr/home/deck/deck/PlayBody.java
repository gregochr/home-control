package org.gregochr.home.deck.deck;

import java.util.LinkedHashMap;
import java.util.Map;

import org.gregochr.home.platform.core.media.MusicItem;
import tools.jackson.databind.json.JsonMapper;

/**
 * The part of a play request's body that a button takes from a variable (docs/STEP-12B.md section 5):
 * {@code "item":{...}} and, when the entry says so, {@code ,"shuffle":...}. The button writes the braces and its own
 * members around it. The JSON mapper writes it from checked values only, with no name in it.
 */
final class PlayBody {

    private static final JsonMapper MAPPER = new JsonMapper();

    private PlayBody() {
    }

    static String of(MusicItem item, Boolean shuffle) {
        Map<String, Object> parts = new LinkedHashMap<>();
        parts.put("provider", item.provider().label());
        parts.put("type", item.type().label());
        parts.put("id", item.id());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("item", parts);
        if (shuffle != null) {
            body.put("shuffle", shuffle);
        }
        String json = MAPPER.writeValueAsString(body);
        return json.substring(1, json.length() - 1);
    }
}
