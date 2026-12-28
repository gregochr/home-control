package org.gregochr.home.history.store;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import org.gregochr.home.platform.core.json.Fields;
import org.gregochr.home.platform.core.json.Json;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reads states as JSON values: member order and {@code 20} against {@code 20.0} are no change. What is stored is
 * always the text that was given, so members are cut out of it rather than written again.
 */
final class StateJson {

    private static final long MAX_CHARS = 1_048_576L;
    private static final int MAX_DEPTH = 32;
    private static final JsonMapper MAPPER = Json.mapper(MAX_CHARS, MAX_DEPTH);
    private static final String REPORTED = "reported";

    private StateJson() {
    }

    /**
     * The text of each member of an object, exactly as written.
     *
     * @param json the object's text
     * @return the members, or an empty map if the text is not an object that can be read
     */
    static Map<String, String> members(String json) {
        Map<String, String> members = new LinkedHashMap<>();
        try (JsonParser parser = MAPPER.createParser(json)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                return Map.of();
            }
            while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
                String name = parser.currentName();
                JsonToken value = parser.nextToken();
                int from = (int) parser.currentTokenLocation().getCharOffset();
                if (value.isStructStart()) {
                    parser.skipChildren();
                } else {
                    parser.finishToken();
                }
                members.put(name, json.substring(from, (int) parser.currentLocation().getCharOffset()).strip());
            }
            return members;
        } catch (JacksonException e) {
            return Map.of();
        }
    }

    /** The text of a state's {@code reported}, or null if it has none or says null. */
    static String reported(String state) {
        String reported = members(state).get(REPORTED);
        return reported == null || "null".equals(reported) ? null : reported;
    }

    /** Whether two {@code reported} say the same; {@code art} is left out, as its id changes at every restart. */
    static boolean sameReported(String one, String other) {
        return same(without(read(one), "art"), without(read(other), "art"));
    }

    /**
     * Whether {@code next} differs from {@code last} in nothing but {@code brightness}, {@code mirek} or
     * {@code volume} while the same ramp runs.
     */
    static boolean onlyTheRampMoved(String last, String next) {
        JsonNode before = read(last);
        JsonNode after = read(next);
        String command = Fields.text(before.path("ramp"), "commandId");
        return command != null && Objects.equals(command, Fields.text(after.path("ramp"), "commandId"))
            && same(withoutLevels(before), withoutLevels(after));
    }

    private static JsonNode withoutLevels(JsonNode state) {
        if (state instanceof ObjectNode object && object.get(REPORTED) instanceof ObjectNode) {
            ObjectNode copy = object.deepCopy();
            ((ObjectNode) copy.get(REPORTED)).remove("brightness");
            ((ObjectNode) copy.get(REPORTED)).remove("mirek");
            ((ObjectNode) copy.get(REPORTED)).remove("volume");
            return copy;
        }
        return state;
    }

    private static JsonNode without(JsonNode node, String name) {
        if (node instanceof ObjectNode object) {
            ObjectNode copy = object.deepCopy();
            copy.remove(name);
            return copy;
        }
        return node;
    }

    /** A stored state that could not be read says nothing. */
    private static JsonNode read(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (JacksonException e) {
            return MAPPER.missingNode();
        }
    }

    private static boolean same(JsonNode one, JsonNode other) {
        if (one.isNumber() && other.isNumber()) {
            return one.decimalValue().compareTo(other.decimalValue()) == 0;
        }
        if (one.isObject() && other.isObject()) {
            return one.size() == other.size() && one.propertyNames().stream()
                .allMatch(name -> other.has(name) && same(one.get(name), other.get(name)));
        }
        if (one.isArray() && other.isArray()) {
            if (one.size() != other.size()) {
                return false;
            }
            for (int i = 0; i < one.size(); i++) {
                if (!same(one.get(i), other.get(i))) {
                    return false;
                }
            }
            return true;
        }
        return one.equals(other);
    }
}
