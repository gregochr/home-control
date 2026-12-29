package org.gregochr.home.history.store;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.gregochr.home.platform.core.json.Fields;
import tools.jackson.core.JacksonException;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.JsonParser;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.TokenStreamFactory;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.DoubleNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reads states as JSON values: member order and {@code 20} against {@code 20.0} are no change. What is stored is
 * always the text that was given, so members are cut out of it rather than written again.
 */
final class StateJson {

    private static final long MAX_CHARS = 1_048_576L;
    private static final int MAX_DEPTH = 32;
    /** Reads and writes states. It keeps no table of names: they would stay in memory between events. */
    static final JsonMapper MAPPER = JsonMapper.builder(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder()
                .maxDocumentLength(MAX_CHARS).maxNestingDepth(MAX_DEPTH).build())
            .disable(TokenStreamFactory.Feature.CANONICALIZE_PROPERTY_NAMES)
            .build())
        .build();
    /** The most a whole snapshot may be. */
    static final int MAX_SNAPSHOT_CHARS = 8 * 1024 * 1024;
    /** The deepest a snapshot is read: each open level is held on the heap. */
    static final int MAX_SPLIT_DEPTH = 100_000;
    /**
     * Only to cut a text into its members, so with no limit on a name, number or text that one absurd resource could
     * reach: it is then unreadable by itself, and hides none of the others. Names are not kept in a table: many that
     * hash alike would fail the whole text, and long ones would stay in memory.
     */
    static final JsonFactory SPLITTER = JsonFactory.builder()
        .streamReadConstraints(StreamReadConstraints.builder()
            .maxDocumentLength(MAX_SNAPSHOT_CHARS).maxNestingDepth(MAX_SPLIT_DEPTH)
            .maxNumberLength(MAX_SNAPSHOT_CHARS).maxNameLength(MAX_SNAPSHOT_CHARS)
            .maxStringLength(MAX_SNAPSHOT_CHARS).build())
        .disable(TokenStreamFactory.Feature.CANONICALIZE_PROPERTY_NAMES)
        .build();
    /** The member of {@code reported} that names those the service does not know yet. */
    static final String UNKNOWN = "unknown";
    private static final String REPORTED = "reported";
    private static final List<String> LIGHT_LEVELS = List.of("brightness", "mirek");
    private static final List<String> OWN_LEVELS = List.of("brightness", "mirek", "volume");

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
        try (JsonParser parser = SPLITTER.createParser(ObjectReadContext.empty(), json)) {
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

    /**
     * A state as a JSON value, without any member that is null: null and missing are the same, at every depth.
     *
     * @param json the state's text
     * @return the state, or null if it is not an object that can be read, or holds a number the store cannot keep
     */
    static ObjectNode state(String json) {
        return read(json) instanceof ObjectNode state && comparable(state)
            ? (ObjectNode) clean(state) : null;
    }

    /**
     * Whether every number can be compared and kept: one beyond a double's range is read as infinite, which has no
     * value to compare and cannot be written back.
     */
    private static boolean comparable(JsonNode node) {
        return node instanceof DoubleNode number ? Double.isFinite(number.doubleValue())
            : node.valueStream().allMatch(StateJson::comparable);
    }

    /** A state's {@code reported}, or null if it has none or says null. */
    static ObjectNode reported(ObjectNode state) {
        return state.get(REPORTED) instanceof ObjectNode reported ? reported : null;
    }

    /** Whether a ramp is at work on the resource: there is one and it is not only scheduled. */
    static boolean ramping(ObjectNode state) {
        JsonNode ramp = state.path("ramp");
        return ramp.isObject() && !"scheduled".equals(Fields.text(ramp, "state"));
    }

    /**
     * Whether {@code next} differs from {@code last} in nothing but {@code brightness}, {@code mirek} or
     * {@code volume} while the same ramp of this resource runs, which one that is only scheduled does not; or in
     * nothing but {@code brightness} or {@code mirek} while a ramp runs on any resource of the service, as rooms and
     * zones share lights.
     *
     * @param last the last stored state
     * @param next the new one
     * @param serviceRamping whether a ramp is at work on any resource of the service
     */
    static boolean onlyALevelMoved(ObjectNode last, ObjectNode next, boolean serviceRamping) {
        if (last == null) {
            return false;
        }
        String command = Fields.text(last.path("ramp"), "commandId");
        boolean itsOwn = command != null && Objects.equals(command, Fields.text(next.path("ramp"), "commandId"))
            // the two ramps are compared too, so the last one is at work if the next is
            && ramping(next) && same(without(last, OWN_LEVELS), without(next, OWN_LEVELS));
        return itsOwn || serviceRamping && same(without(last, LIGHT_LEVELS), without(next, LIGHT_LEVELS));
    }

    /** A JSON object kept by the store, or an empty one. */
    static ObjectNode object(String json) {
        return json != null && read(json) instanceof ObjectNode object ? object : MAPPER.createObjectNode();
    }

    /** The names in a JSON array kept by the store. */
    static Set<String> names(String json) {
        Set<String> names = new LinkedHashSet<>();
        read(json).forEach(name -> names.add(name.asString()));
        return names;
    }

    /**
     * What a {@code reported} says it does not know.
     *
     * @param reported a state's {@code reported}
     * @return the names, none if it has no {@code unknown}; null if that is not an array of names
     */
    static Set<String> unknownNames(ObjectNode reported) {
        JsonNode member = reported.get(UNKNOWN);
        if (member == null) {
            return new LinkedHashSet<>();
        }
        if (!member.isArray()) {
            return null;
        }
        Set<String> names = new LinkedHashSet<>();
        for (JsonNode name : member) {
            if (!name.isString()) {
                return null;
            }
            names.add(name.stringValue());
        }
        return names;
    }

    static String text(Object value) {
        return MAPPER.writeValueAsString(value);
    }

    private static JsonNode clean(JsonNode node) {
        if (node instanceof ObjectNode object) {
            ObjectNode copy = MAPPER.createObjectNode();
            object.properties().stream().filter(member -> !member.getValue().isNull())
                .forEach(member -> copy.set(member.getKey(), clean(member.getValue())));
            return copy;
        }
        if (node instanceof ArrayNode array) {
            ArrayNode copy = MAPPER.createArrayNode();
            array.forEach(element -> copy.add(clean(element)));
            return copy;
        }
        return node;
    }

    private static ObjectNode without(ObjectNode state, List<String> levels) {
        ObjectNode copy = state.deepCopy();
        if (copy.get(REPORTED) instanceof ObjectNode reported) {
            levels.forEach(reported::remove);
        }
        return copy;
    }

    /** Text that cannot be read says nothing. */
    private static JsonNode read(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (JacksonException e) {
            return MAPPER.missingNode();
        }
    }

    /** Whether two values say the same: member order and {@code 20} against {@code 20.0} are no difference. */
    static boolean same(JsonNode one, JsonNode other) {
        if (one == null || other == null) {
            return one == other;
        }
        if (one.isNumber() && other.isNumber()) {
            return one.decimalValue().compareTo(other.decimalValue()) == 0;
        }
        if (one.isObject() && other.isObject()) {
            return sameMembers(one, other);
        }
        if (one.isArray() && other.isArray()) {
            return sameElements(one, other);
        }
        return one.equals(other);
    }

    private static boolean sameMembers(JsonNode one, JsonNode other) {
        return one.size() == other.size() && one.propertyNames().stream()
            .allMatch(name -> other.has(name) && same(one.get(name), other.get(name)));
    }

    private static boolean sameElements(JsonNode one, JsonNode other) {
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
}
