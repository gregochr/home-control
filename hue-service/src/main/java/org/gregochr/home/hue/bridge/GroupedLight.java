package org.gregochr.home.hue.bridge;

/**
 * A {@code grouped_light}: the on and brightness of a room, a zone or the whole home.
 *
 * @param id the Hue id
 * @param owner the room, zone or {@code bridge_home} it belongs to
 * @param on whether any light is on
 * @param dimming the group's brightness
 */
public record GroupedLight(String id, ResourceRef owner, OnState on, Dimming dimming) {
}
