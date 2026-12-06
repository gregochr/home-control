package org.gregochr.home.hue.bridge;

/**
 * A {@code light}: what v1 reads of it. The optional capabilities are null when the light lacks them.
 *
 * @param id the light's Hue id
 * @param owner the device that carries it
 * @param metadata its name
 * @param on whether it is on
 * @param dimming its brightness, if dimmable
 * @param colorTemperature its colour temperature, if it has one
 * @param color its colour, if it has one
 * @param gradient its gradient, if it has one
 * @param effects its effects, if it has any
 */
public record Light(String id, ResourceRef owner, Metadata metadata, OnState on, Dimming dimming,
        ColorTemperature colorTemperature, Color color, Gradient gradient, Effects effects) {
}
