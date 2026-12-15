package org.gregochr.home.platform.web.openapi;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A JSON object, described for the OpenAPI document as a named schema. It holds text, numbers and plain records
 * only: a service names no springdoc or swagger type.
 *
 * @param schema the name of the schema in the document's components
 * @param description what the object is, or blank for none
 * @param fields its fields, in the order they are listed
 * @param example an example of the object, or empty for none
 * @param alternatives which sets of fields a body must carry, beyond the required ones
 */
public record ObjectSpec(String schema, String description, List<FieldSpec> fields, Map<String, Object> example,
                         Alternatives alternatives) {

    /**
     * A rule that a body must carry one of several sets of fields, such as "at least one of on, brightness and
     * mirek".
     *
     * @param exactlyOne true if exactly one set must be complete, false if at least one must
     * @param sets the sets of field names; each is complete when every field in it is present
     */
    public record Alternatives(boolean exactlyOne, List<List<String>> sets) {

        /** No rule. */
        public static final Alternatives NONE = new Alternatives(false, List.of());

        /**
         * Copies the sets.
         *
         * @throws NullPointerException if the sets are null
         */
        public Alternatives {
            sets = sets.stream().map(List::copyOf).toList();
        }

        /**
         * Says whether there is no rule.
         *
         * @return true if there are no sets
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
        Set<String> names = new HashSet<>();
        for (FieldSpec field : fields) {
            if (!names.add(field.name())) {
                throw new IllegalArgumentException("Two fields are called " + field.name());
            }
        }
        for (List<String> set : alternatives.sets()) {
            if (!names.containsAll(set)) {
                throw new IllegalArgumentException("An alternative names a field that is not there: " + set);
            }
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
        return new ObjectSpec(schema, "", List.of(fields), Map.of(), Alternatives.NONE);
    }

    /**
     * Says what the object is.
     *
     * @param text the description
     * @return the changed copy
     */
    public ObjectSpec describe(String text) {
        return new ObjectSpec(schema, text, fields, example, alternatives);
    }

    /**
     * Gives an example of the object.
     *
     * @param sample the example
     * @return the changed copy
     */
    public ObjectSpec example(Map<String, Object> sample) {
        return new ObjectSpec(schema, description, fields, sample, alternatives);
    }

    /**
     * Requires at least one of the sets of fields to be complete.
     *
     * @param sets the sets of field names
     * @return the changed copy
     */
    public ObjectSpec atLeastOneOf(List<List<String>> sets) {
        return new ObjectSpec(schema, description, fields, example, new Alternatives(false, sets));
    }

    /**
     * Requires exactly one of the sets of fields to be complete.
     *
     * @param sets the sets of field names
     * @return the changed copy
     */
    public ObjectSpec exactlyOneOf(List<List<String>> sets) {
        return new ObjectSpec(schema, description, fields, example, new Alternatives(true, sets));
    }
}
