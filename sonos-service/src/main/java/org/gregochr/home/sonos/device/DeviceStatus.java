package org.gregochr.home.sonos.device;

/**
 * Counts for the service's health: never an address or an id.
 *
 * @param players the visible players
 * @param online how many of them are reachable
 * @param apiDisabled how many answered 401 or 403
 * @param subscriptions how many subscriptions are active
 * @param eventsSilent whether any subscription is silent, or eventing is off
 */
public record DeviceStatus(int players, int online, int apiDisabled, int subscriptions, boolean eventsSilent) {
}
