package org.gregochr.home.hue.bridge;

/**
 * A light's {@code color_temperature}.
 *
 * @param mirek the colour temperature, or null while the light shows a colour
 * @param mirekValid whether {@code mirek} is the light's current state
 * @param mirekSchema the range the light accepts
 */
public record ColorTemperature(Integer mirek, boolean mirekValid, MirekSchema mirekSchema) {
}
