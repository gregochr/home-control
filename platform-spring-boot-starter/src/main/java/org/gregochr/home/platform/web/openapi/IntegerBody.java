package org.gregochr.home.platform.web.openapi;

import java.util.Objects;

/**
 * A request body that is one required integer field, such as {@code {"volume": 30}}, described for the OpenAPI
 * document. It holds text and numbers only: a service names no springdoc or swagger type.
 *
 * @param schema the name of the schema in the document's components
 * @param field the name of the required field
 * @param minimum the lowest value the field takes
 * @param maximum the highest value the field takes
 * @param example the value shown in the example body
 */
public record IntegerBody(String schema, String field, int minimum, int maximum, int example) {

    /** Checks the names and that the example lies within the range, which also rules out an empty range. */
    public IntegerBody {
        Objects.requireNonNull(schema, "schema");
        Objects.requireNonNull(field, "field");
        if (example < minimum || example > maximum) {
            throw new IllegalArgumentException("The example must lie within the range minimum to maximum");
        }
    }
}
