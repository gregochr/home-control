package org.gregochr.home.hue.bridge;

import java.net.URI;

/**
 * Where the bridge is and the key that opens it.
 *
 * @param base the bridge's base URI, such as {@code https://192.0.2.10}
 * @param appKey the application key sent as {@code hue-application-key}
 */
public record BridgeEndpoint(URI base, AppKey appKey) {

    /**
     * Points at the bridge on its HTTPS port.
     *
     * @param settings the bridge's validated address
     * @param appKey the key
     * @return the endpoint
     */
    public static BridgeEndpoint of(BridgeSettings settings, AppKey appKey) {
        String host = settings.bridgeIp().indexOf(':') >= 0 ? "[" + settings.bridgeIp() + "]" : settings.bridgeIp();
        return new BridgeEndpoint(URI.create("https://" + host), appKey);
    }

    /**
     * Returns the URI of a path on the bridge.
     *
     * @param path an absolute path
     * @return the URI
     */
    public URI resolve(String path) {
        return URI.create(base + path);
    }
}
