package org.gregochr.home.hue.catalogue;

/**
 * The reported state of a room or zone (PLAN 6.1). {@code brightness} and {@code activeScene} are null, and shown
 * as null, when the group has no dimmable lights or no single active scene.
 *
 * @param id the group's opaque id
 * @param online the bridge's online flag
 * @param on whether the group's lights are on, from its grouped light
 * @param brightness the grouped light's brightness in percent, two decimals
 * @param activeScene the key of the one active scene in the group, or null
 */
public record GroupState(String id, boolean online, Boolean on, Double brightness, String activeScene) {
}
