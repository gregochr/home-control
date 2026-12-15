package org.gregochr.home.platform.web.openapi;

import java.util.Objects;
import java.util.Optional;

/**
 * The state of one kind of resource, described for the OpenAPI document: what its {@code reported} object holds and,
 * if it has any, what its {@code desired} object holds.
 *
 * @param reported the reported state
 * @param desired the desired state, or empty if the kind has none
 */
public record StateSpec(ObjectSpec reported, Optional<ObjectSpec> desired) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public StateSpec {
        Objects.requireNonNull(reported, "reported");
        Objects.requireNonNull(desired, "desired");
    }

    /**
     * A kind with reported state only.
     *
     * @param reported the reported state
     * @return the spec
     */
    public static StateSpec reportedOnly(ObjectSpec reported) {
        return new StateSpec(reported, Optional.empty());
    }

    /**
     * A kind with reported and desired state.
     *
     * @param reported the reported state
     * @param desired the desired state
     * @return the spec
     */
    public static StateSpec of(ObjectSpec reported, ObjectSpec desired) {
        return new StateSpec(reported, Optional.of(desired));
    }
}
