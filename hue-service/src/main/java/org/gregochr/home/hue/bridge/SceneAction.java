package org.gregochr.home.hue.bridge;

/**
 * One of a scene's {@code actions}.
 *
 * @param target the light it acts on
 * @param action what it sets
 */
public record SceneAction(ResourceRef target, ActionState action) {
}
