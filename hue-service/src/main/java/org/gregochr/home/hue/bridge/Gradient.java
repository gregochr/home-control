package org.gregochr.home.hue.bridge;

import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * A gradient light's {@code gradient}. The read-only fields are not kept, so they can never be written back.
 *
 * @param points the colour points, as the bridge sent them
 * @param mode the gradient mode
 */
public record Gradient(List<JsonNode> points, String mode) {

    /**
     * Copies the points.
     *
     * @param points the colour points
     * @param mode the gradient mode
     */
    public Gradient {
        points = Copies.list(points);
    }
}
