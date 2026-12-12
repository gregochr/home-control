package org.gregochr.home.admin.read;

import org.gregochr.home.platform.core.json.Fields;
import tools.jackson.databind.JsonNode;

/** Reads {@code GET /actuator/health} for its status and nothing else. */
public final class HealthReader {

    private HealthReader() {
    }

    /**
     * Reads a health body.
     *
     * @param root the parsed body
     * @return the status, empty if the body names none, or why there is none if it is not an object
     */
    public static Read<Health> read(JsonNode root) {
        if (!root.isObject()) {
            return new Read.Missing<>(Read.BAD_JSON);
        }
        String status = Fields.text(root, "status");
        return new Read.Got<>(new Health(status == null ? "" : status));
    }
}
