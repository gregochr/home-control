package org.gregochr.home.platform.core.json;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.text.DeviceText;
import tools.jackson.databind.JsonNode;

/**
 * A tolerant reader's field accessors: each answers null when the field is missing, null or of another type, so a
 * service that adds or changes a field never breaks the client that reads it. Text is cleaned and bounded on the way
 * in.
 */
public final class Fields {

    /** The longest text kept, in code points: enough for any title or name a client might show. */
    public static final int TEXT_MAX = 200;

    /** The most elements a list of strings may have before it is read as unknown. */
    public static final int LIST_MAX = 64;

    private Fields() {
    }

    /**
     * Reads a boolean member.
     *
     * @param parent the object that holds the member
     * @param name the member's name
     * @return its value, or null if it is missing or not a boolean
     */
    public static Boolean bool(JsonNode parent, String name) {
        JsonNode node = parent.path(name);
        return node.isBoolean() ? node.booleanValue() : null;
    }

    /**
     * Reads a number member as a finite double.
     *
     * @param parent the object that holds the member
     * @param name the member's name
     * @return its value, or null if it is missing, not a number, not finite, or an integer too large for a long
     */
    public static Double decimal(JsonNode parent, String name) {
        JsonNode node = parent.path(name);
        // doubleValue() throws on an integer of hundreds of digits, so only a float, or an integer that fits a long,
        // is read: anything else (a string, a huge integer) is a value no client has use for.
        if (!node.isFloatingPointNumber() && !node.canConvertToLong()) {
            return null;
        }
        double value = node.doubleValue();
        return Double.isFinite(value) ? value : null;
    }

    /**
     * Reads an integer member.
     *
     * @param parent the object that holds the member
     * @param name the member's name
     * @return its value, or null if it is missing or not an integer that fits an {@code int}
     */
    public static Integer integer(JsonNode parent, String name) {
        JsonNode node = parent.path(name);
        return node.canConvertToInt() ? node.intValue() : null;
    }

    /**
     * Reads a text member, cleaned by {@link DeviceText#sanitize} and cut to {@link #TEXT_MAX} code points.
     *
     * @param parent the object that holds the member
     * @param name the member's name
     * @return the cleaned text, or null if the member is missing or not a string
     */
    public static String text(JsonNode parent, String name) {
        JsonNode node = parent.path(name);
        return node.isString() ? DeviceText.sanitize(node.stringValue(), TEXT_MAX) : null;
    }

    /**
     * Says whether a member is a JSON {@code true}: what "gone" means.
     *
     * @param parent the object that holds the member
     * @param name the member's name
     * @return true only for a boolean {@code true}
     */
    public static boolean isTrue(JsonNode parent, String name) {
        return Boolean.TRUE.equals(bool(parent, name));
    }

    /**
     * Reads a list of strings, each cleaned as {@link #text} does.
     *
     * @param parent the object that holds the member
     * @param name the member's name
     * @return the list, or null if the member is not an array of strings or has more than {@link #LIST_MAX} elements
     */
    public static List<String> strings(JsonNode parent, String name) {
        JsonNode node = parent.path(name);
        if (!node.isArray() || node.size() > LIST_MAX) {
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
