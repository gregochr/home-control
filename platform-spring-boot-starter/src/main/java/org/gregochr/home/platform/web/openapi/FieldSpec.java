package org.gregochr.home.platform.web.openapi;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

import org.gregochr.home.platform.core.state.Unknown;

/**
 * One field of a JSON object, described for the OpenAPI document. It holds text and numbers only: a service names no
 * springdoc or swagger type. A field is built from a factory for its kind and refined with the methods that return a
 * changed copy.
 *
 * @param name the field's name
 * @param kind its JSON type
 * @param presence whether it must be present, and whether it may be JSON null
 * @param limits the bounds on its value
 * @param values the only values a string field takes, or none to allow any
 * @param object the schema of an {@link Kind#OBJECT} or {@link Kind#OBJECT_ARRAY} field, otherwise null
 * @param description what the field means, or blank for none
 */
public record FieldSpec(String name, Kind kind, Presence presence, Limits limits, List<String> values,
                        ObjectSpec object, String description) {

    /** The JSON type of a field. */
    public enum Kind {
        /** A string. */
        STRING,
        /** A 32-bit integer. */
        INTEGER,
        /** A number, with or without a fraction. */
        NUMBER,
        /** A boolean. */
        BOOLEAN,
        /** An array of strings. */
        STRING_ARRAY,
        /** A string holding an ISO-8601 instant. */
        DATE_TIME,
        /** An object described by another {@link ObjectSpec}. */
        OBJECT,
        /** An array of objects described by another {@link ObjectSpec}. */
        OBJECT_ARRAY
    }

    /** Whether a field must be present and whether it may be JSON null. */
    public enum Presence {
        /** Present, and not null. */
        REQUIRED,
        /** May be left out, but is not null when present. */
        OPTIONAL,
        /** May be left out or null. */
        NULLABLE
    }

    /**
     * The bounds on a field's value; each is null when it does not apply.
     *
     * @param minimum the lowest value, or null
     * @param maximum the highest value, or null
     * @param exclusiveMinimum true if the value must be above {@code minimum}, not merely at it
     * @param maxItems the most items of a string array, or null
     * @param maxLength the most characters of a string, or null
     * @param minLength the fewest characters of a string, or null
     */
    public record Limits(BigDecimal minimum, BigDecimal maximum, boolean exclusiveMinimum, Integer maxItems,
                         Integer maxLength, Integer minLength) {

        /** No bounds. */
        public static final Limits NONE = new Limits(null, null, false, null, null, null);

        /**
         * Checks that the range is not empty.
         *
         * @throws IllegalArgumentException if the minimum is above the maximum, or a count is negative
         */
        public Limits {
            if (minimum != null && maximum != null && minimum.compareTo(maximum) > 0) {
                throw new IllegalArgumentException("The minimum must not be above the maximum");
            }
            if (maxItems != null && maxItems < 0 || maxLength != null && maxLength < 0
                || minLength != null && minLength < 0) {
                throw new IllegalArgumentException("A count limit must not be negative");
            }
        }
    }

    /**
     * Checks the parts and copies the values.
     *
     * @throws NullPointerException if the name, kind, presence, limits, values or description is null, or an object
     *     field has no schema
     * @throws IllegalArgumentException if the name is blank, or a field that is not an object has a schema
     */
    public FieldSpec {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(presence, "presence");
        Objects.requireNonNull(limits, "limits");
        Objects.requireNonNull(description, "description");
        values = List.copyOf(values);
        if (Objects.requireNonNull(name, "name").isBlank()) {
            throw new IllegalArgumentException("A field needs a name");
        }
        if (kind == Kind.OBJECT || kind == Kind.OBJECT_ARRAY) {
            Objects.requireNonNull(object, "object");
        } else if (object != null) {
            throw new IllegalArgumentException("Only an object field has a schema");
        }
    }

    private static FieldSpec of(String name, Kind kind) {
        return new FieldSpec(name, kind, Presence.OPTIONAL, Limits.NONE, List.of(), null, "");
    }

    /**
     * An optional string field.
     *
     * @param name the field's name
     * @return the field
     */
    public static FieldSpec string(String name) {
        return of(name, Kind.STRING);
    }

    /**
     * An optional integer field (32 bits).
     *
     * @param name the field's name
     * @return the field
     */
    public static FieldSpec integer(String name) {
        return of(name, Kind.INTEGER);
    }

    /**
     * An optional number field.
     *
     * @param name the field's name
     * @return the field
     */
    public static FieldSpec number(String name) {
        return of(name, Kind.NUMBER);
    }

    /**
     * An optional boolean field.
     *
     * @param name the field's name
     * @return the field
     */
    public static FieldSpec bool(String name) {
        return of(name, Kind.BOOLEAN);
    }

    /**
     * An optional field holding an array of strings.
     *
     * @param name the field's name
     * @return the field
     */
    public static FieldSpec strings(String name) {
        return of(name, Kind.STRING_ARRAY);
    }

    /**
     * The {@code unknown} member of a reported state, the same in every service (ADR-0045).
     *
     * @return the field
     */
    public static FieldSpec unknownMembers() {
        return strings(Unknown.MEMBER).describe("The members the service does not know yet, sorted; left out when "
            + "it knows them all. A member named here is not stood by: it shows the last value heard or a "
            + "placeholder. Every other member is the service's word, null meaning empty");
    }

    /**
     * An optional field holding an ISO-8601 instant as a string.
     *
     * @param name the field's name
     * @return the field
     */
    public static FieldSpec dateTime(String name) {
        return of(name, Kind.DATE_TIME);
    }

    /**
     * An optional field holding an object of another schema.
     *
     * @param name the field's name
     * @param schema the object's schema
     * @return the field
     */
    public static FieldSpec object(String name, ObjectSpec schema) {
        return new FieldSpec(name, Kind.OBJECT, Presence.OPTIONAL, Limits.NONE, List.of(), schema, "");
    }

    /**
     * An optional field holding an array of objects of another schema.
     *
     * @param name the field's name
     * @param schema the schema of each object
     * @return the field
     */
    public static FieldSpec objects(String name, ObjectSpec schema) {
        return new FieldSpec(name, Kind.OBJECT_ARRAY, Presence.OPTIONAL, Limits.NONE, List.of(), schema, "");
    }

    /**
     * Makes the field required.
     *
     * @return the changed copy
     */
    public FieldSpec required() {
        return new FieldSpec(name, kind, Presence.REQUIRED, limits, values, object, description);
    }

    /**
     * Lets the field be left out or JSON null.
     *
     * @return the changed copy
     */
    public FieldSpec nullable() {
        return new FieldSpec(name, kind, Presence.NULLABLE, limits, values, object, description);
    }

    /**
     * Bounds the value from {@code minimum} to {@code maximum}, both included.
     *
     * @param minimum the lowest value
     * @param maximum the highest value
     * @return the changed copy
     */
    public FieldSpec range(long minimum, long maximum) {
        return withLimits(new Limits(BigDecimal.valueOf(minimum), BigDecimal.valueOf(maximum), false,
            limits.maxItems(), limits.maxLength(), limits.minLength()));
    }

    /**
     * Bounds the value to above {@code exclusiveMinimum} and up to {@code maximum}.
     *
     * @param exclusiveMinimum the value that is too low
     * @param maximum the highest value
     * @return the changed copy
     */
    public FieldSpec above(long exclusiveMinimum, long maximum) {
        return withLimits(new Limits(BigDecimal.valueOf(exclusiveMinimum), BigDecimal.valueOf(maximum), true,
            limits.maxItems(), limits.maxLength(), limits.minLength()));
    }

    /**
     * Allows at most this many items in a string array.
     *
     * @param count the most items
     * @return the changed copy
     */
    public FieldSpec maxItems(int count) {
        return withLimits(new Limits(limits.minimum(), limits.maximum(), limits.exclusiveMinimum(), count,
            limits.maxLength(), limits.minLength()));
    }

    /**
     * Allows at most this many characters in a string.
     *
     * @param count the most characters
     * @return the changed copy
     */
    public FieldSpec maxLength(int count) {
        return withLimits(new Limits(limits.minimum(), limits.maximum(), limits.exclusiveMinimum(),
            limits.maxItems(), count, limits.minLength()));
    }

    /**
     * Requires at least this many characters in a string.
     *
     * @param count the fewest characters
     * @return the changed copy
     */
    public FieldSpec minLength(int count) {
        return withLimits(new Limits(limits.minimum(), limits.maximum(), limits.exclusiveMinimum(),
            limits.maxItems(), limits.maxLength(), count));
    }

    /**
     * Allows only these values.
     *
     * @param allowed the values
     * @return the changed copy
     */
    public FieldSpec oneOf(String... allowed) {
        return new FieldSpec(name, kind, presence, limits, List.of(allowed), object, description);
    }

    /**
     * Says what the field means.
     *
     * @param text the description
     * @return the changed copy
     */
    public FieldSpec describe(String text) {
        return new FieldSpec(name, kind, presence, limits, values, object, text);
    }

    private FieldSpec withLimits(Limits changed) {
        return new FieldSpec(name, kind, presence, changed, values, object, description);
    }
}
