package org.gregochr.home.hue.bridge;

/**
 * The state a scene action sets.
 *
 * @param on the on state it sets
 * @param dimming the brightness it sets
 */
public record ActionState(OnState on, Dimming dimming) {
}
