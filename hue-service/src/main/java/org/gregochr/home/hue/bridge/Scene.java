package org.gregochr.home.hue.bridge;

import java.util.List;

/**
 * A {@code scene}.
 *
 * @param id the Hue id
 * @param metadata the name
 * @param group the room or zone it belongs to
 * @param status whether it is active
 * @param actions what it does to each light
 */
public record Scene(String id, Metadata metadata, ResourceRef group, SceneStatus status, List<SceneAction> actions) {

    /**
     * Copies the actions.
     *
     * @param id the Hue id
     * @param metadata the name
     * @param group the room or zone
     * @param status whether it is active
     * @param actions what it does
     */
    public Scene {
        actions = Copies.list(actions);
    }
}
