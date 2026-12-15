package org.gregochr.home.platform.web.openapi;

import java.util.Objects;

/**
 * The request body of an operation, described for the OpenAPI document.
 *
 * @param object the JSON object it carries
 * @param required true if the request is refused without it
 */
public record BodySpec(ObjectSpec object, boolean required) {

    /**
     * Checks the object.
     *
     * @throws NullPointerException if the object is null
     */
    public BodySpec {
        Objects.requireNonNull(object, "object");
    }

    /**
     * A body the request must carry.
     *
     * @param object the JSON object it carries
     * @return the body
     */
    public static BodySpec required(ObjectSpec object) {
        return new BodySpec(object, true);
    }

    /**
     * A body the request may leave out.
     *
     * @param object the JSON object it carries
     * @return the body
     */
    public static BodySpec optional(ObjectSpec object) {
        return new BodySpec(object, false);
    }
}
