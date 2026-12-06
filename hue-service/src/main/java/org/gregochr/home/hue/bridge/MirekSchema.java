package org.gregochr.home.hue.bridge;

/**
 * The range a light's colour temperature may take.
 *
 * @param mirekMinimum the lowest mirek (the coolest light)
 * @param mirekMaximum the highest mirek (the warmest light)
 */
public record MirekSchema(Integer mirekMinimum, Integer mirekMaximum) {
}
