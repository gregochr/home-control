package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * One Hue scene on the Favourites and scenes page.
 *
 * @param sceneName the scene's display name, or its key when it has none
 * @param sceneKey the scene's key
 * @param sceneHasLevel whether the catalogue gave the scene's intended level
 * @param sceneLevel the level as a percentage, such as {@code 36 %}; empty when there is none
 * @param sceneActive whether the scene's group reports this scene as the active one
 * @param sceneRequest the request to copy, {@code POST /v1/scenes/<key>/recall}
 */
public record SceneRow(String sceneName, String sceneKey, boolean sceneHasLevel, String sceneLevel,
        boolean sceneActive, String sceneRequest) {

    /**
     * Checks the text parts.
     *
     * @throws NullPointerException if a text is null
     */
    public SceneRow {
        Objects.requireNonNull(sceneName, "sceneName");
        Objects.requireNonNull(sceneKey, "sceneKey");
        Objects.requireNonNull(sceneLevel, "sceneLevel");
        Objects.requireNonNull(sceneRequest, "sceneRequest");
    }
}
