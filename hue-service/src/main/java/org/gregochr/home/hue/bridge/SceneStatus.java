package org.gregochr.home.hue.bridge;

/**
 * A scene's {@code status}.
 *
 * @param active {@code inactive}, {@code static} or {@code dynamic_palette}
 */
public record SceneStatus(String active) {
}
