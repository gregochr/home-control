package org.gregochr.home.hue.bridge;

/**
 * The {@code bridge} resource.
 *
 * @param id the Hue id
 * @param bridgeId the bridge's ID, 16 hex characters
 */
public record BridgeResource(String id, String bridgeId) {
}
