package org.gregochr.home.hue.bridge;

/**
 * A light's {@code color}; v1 reads only {@code xy}.
 *
 * @param xy the colour
 */
public record Color(Xy xy) {
}
