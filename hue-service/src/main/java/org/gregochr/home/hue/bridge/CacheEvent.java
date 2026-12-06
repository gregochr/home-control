package org.gregochr.home.hue.bridge;

import tools.jackson.databind.JsonNode;

/**
 * One resource change from the event stream. An update carries only the id, the type and the changed
 * sub-objects.
 *
 * @param kind what happened
 * @param data the resource object from the event's {@code data} array
 */
public record CacheEvent(Kind kind, JsonNode data) {

    /** What an event did to a resource. */
    public enum Kind {

        /** The resource appeared. */
        ADD,

        /** Some of its fields changed. */
        UPDATE,

        /** It is gone. */
        DELETE
    }
}
