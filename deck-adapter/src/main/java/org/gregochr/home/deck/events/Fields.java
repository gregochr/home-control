package org.gregochr.home.deck.events;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.text.DeviceText;
import tools.jackson.databind.JsonNode;

/**
 * The tolerant reader's field accessors: each answers null when the field is missing, null or of another type, so a
 * service that adds or changes a field never breaks the adapter. Text is cleaned and bounded on the way in.
 */
final class Fields {

    /** The longest text kept, in code points: enough for any title the deck might cut down. */
    static final int TEXT_MAX = 200;

    private static final int MEMBERS_MAX = 64;

    private Fields() {
    }

    static Boolean bool(JsonNode parent, String name) {
        JsonNode node = parent.path(name);
        return node.isBoolean() ? node.booleanValue() : null;
    }

    static Double decimal(JsonNode parent, String name) {
        JsonNode node = parent.path(name);
        // doubleValue() throws on an integer of hundreds of digits, so only a float, or an integer that fits a long,
        // is read: anything else is a value this adapter has no use for.
        if (!node.isFloatingPointNumber() && !(node.isIntegralNumber() && node.canConvertToLong())) {
            return null;
        }
        double value = node.doubleValue();
        return Double.isFinite(value) ? value : null;
    }

    static Integer integer(JsonNode parent, String name) {
        JsonNode node = parent.path(name);
        return node.isNumber() && node.canConvertToInt() ? node.intValue() : null;
    }

    static String text(JsonNode parent, String name) {
        JsonNode node = parent.path(name);
        return node.isString() ? DeviceText.sanitize(node.stringValue(), TEXT_MAX) : null;
    }

    /** True only for a JSON {@code true}: what "gone" means. */
    static boolean isTrue(JsonNode parent, String name) {
        return Boolean.TRUE.equals(bool(parent, name));
    }

    /** A list of strings, or null if the field is not an array of strings (or has more than the bound). */
    static List<String> strings(JsonNode parent, String name) {
        JsonNode node = parent.path(name);
        if (!node.isArray() || node.size() > MEMBERS_MAX) {
            return null;
        }
        List<String> values = new ArrayList<>();
        for (JsonNode element : node) {
            if (!element.isString()) {
                return null;
            }
            values.add(DeviceText.sanitize(element.stringValue(), TEXT_MAX));
        }
        return values;
    }
}
