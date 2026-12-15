package org.gregochr.home.platform.web.openapi;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * A JSON object, described for the OpenAPI document as a named schema. It holds text, numbers and plain records
 * only: a service names no springdoc or swagger type.
 *
 * @param schema the name of the schema in the document's components
 * @param description what the object is, or blank for none
 * @param fields its fields, in the order they are listed
 * @param example an example of the object, or empty for none
 * @param alternatives which sets of fields a body must carry, beyond the required ones
 * @param refused the combinations of fields a body must not be
 */
public record ObjectSpec(String schema, String description, List<FieldSpec> fields, Map<String, Object> example,
                         Alternatives alternatives, List<Alternative> refused) {

    /**
     * A combination of fields: those that must be present, those that must be absent and those that must hold a
     * given value (which also makes them present).
     *
     * @param required the fields that must be present
     * @param absent the fields that must not be present
     * @param equal the fields that must hold exactly this value, by name
     */
    public record Alternative(List<String> required, List<String> absent, Map<String, Object> equal) {

        /**
         * Copies the parts.
         *
         * @throws NullPointerException if a part is null
         */
        public Alternative {
            required = List.copyOf(required);
            absent = List.copyOf(absent);
            equal = Collections.unmodifiableMap(new TreeMap<>(equal));
        }

        /**
         * An alternative in which these fields are present.
         *
         * @param names the fields
         * @return the alternative
         */
        public static Alternative having(String... names) {
            return new Alternative(List.of(names), List.of(), Map.of());
        }

        /**
         * The same alternative, in which these fields are also absent.
         *
         * @param names the fields
         * @return the changed copy
         */
        public Alternative without(String... names) {
            return new Alternative(required, List.of(names), equal);
        }

        /**
         * The same alternative, in which this field also holds exactly this value.
         *
         * @param field the field
         * @param value the value it holds
         * @return the changed copy
         */
        public Alternative where(String field, Object value) {
            Map<String, Object> changed = new TreeMap<>(equal);
            changed.put(field, Objects.requireNonNull(value, "value"));
            return new Alternative(required, absent, changed);
        }

        /**
         * Every field the alternative names.
         *
         * @return the names
         */
        Set<String> names() {
            Set<String> names = new HashSet<>(required);
            names.addAll(absent);
            names.addAll(equal.keySet());
            return names;
        }
    }

    /**
     * A rule that a body must be one of several alternatives, such as "at least one of on, brightness and mirek".
     *
     * @param exactlyOne true if exactly one alternative must hold, false if at least one must
     * @param sets the alternatives
     */
    public record Alternatives(boolean exactlyOne, List<Alternative> sets) {

        /** No rule. */
        public static final Alternatives NONE = new Alternatives(false, List.of());

        /**
         * Copies the alternatives.
         *
         * @throws NullPointerException if the alternatives are null
         */
        public Alternatives {
            sets = List.copyOf(sets);
        }

        /**
         * Says whether there is no rule.
         *
         * @return true if there are no alternatives
         */
        public boolean isNone() {
            return sets.isEmpty();
        }
    }

    /**
     * Checks the names and copies the parts.
     *
     * @throws NullPointerException if a part is null
     * @throws IllegalArgumentException if the schema name is blank, two fields share a name, or an alternative
     *     names a field the object does not have
     */
    public ObjectSpec {
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(alternatives, "alternatives");
        if (Objects.requireNonNull(schema, "schema").isBlank()) {
            throw new IllegalArgumentException("A schema needs a name");
        }
        fields = List.copyOf(fields);
        example = Map.copyOf(example);
        refused = List.copyOf(refused);
        Set<String> names = new HashSet<>();
        for (FieldSpec field : fields) {
            if (!names.add(field.name())) {
                throw new IllegalArgumentException("Two fields are called " + field.name());
            }
        }
        Set<String> used = new HashSet<>();
        alternatives.sets().forEach(set -> used.addAll(set.names()));
        refused.forEach(set -> used.addAll(set.names()));
        if (!names.containsAll(used)) {
            throw new IllegalArgumentException("An alternative names a field that is not there: " + used);
        }
    }

    /**
     * An object with these fields and nothing else described.
     *
     * @param schema the name of the schema
     * @param fields its fields
     * @return the object
     */
    public static ObjectSpec of(String schema, FieldSpec... fields) {
        return new ObjectSpec(schema, "", Arrays.asList(fields), Map.of(), Alternatives.NONE, List.of());
    }

    /**
     * Says what the object is.
     *
     * @param text the description
     * @return the changed copy
     */
    public ObjectSpec describe(String text) {
        return new ObjectSpec(schema, text, fields, example, alternatives, refused);
    }

    /**
     * Gives an example of the object.
     *
     * @param sample the example
     * @return the changed copy
     */
    public ObjectSpec example(Map<String, Object> sample) {
        return new ObjectSpec(schema, description, fields, sample, alternatives, refused);
    }

    /**
     * Requires at least one of the alternatives to hold.
     *
     * @param sets the alternatives
     * @return the changed copy
     */
    public ObjectSpec atLeastOneOf(List<Alternative> sets) {
        return new ObjectSpec(schema, description, fields, example, new Alternatives(false, sets), refused);
    }

    /**
     * Requires exactly one of the alternatives to hold.
     *
     * @param sets the alternatives
     * @return the changed copy
     */
    public ObjectSpec exactlyOneOf(List<Alternative> sets) {
        return new ObjectSpec(schema, description, fields, example, new Alternatives(true, sets), refused);
    }

    /**
     * Refuses a body in which any of these alternatives holds.
     *
     * @param combinations the alternatives that must not hold
     * @return the changed copy
     */
    public ObjectSpec refusing(List<Alternative> combinations) {
        return new ObjectSpec(schema, description, fields, example, alternatives, combinations);
    }
}
