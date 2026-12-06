package org.gregochr.home.hue.config;

import java.nio.file.Path;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The {@code hue} section of {@code config.yaml} (PLAN 4). The rules for each value live in plain classes that
 * the wiring calls at startup: {@code BridgeSettings} for the bridge's address, ID and pin, and {@code PinRules} for
 * the pins. A release may only add optional keys.
 *
 * <p>The app key is not here. There is no {@code hue.app-key} property, so no environment variable or other
 * property source can supply it; only the file at {@code appKeyFile} does.
 *
 * @param serverPort the port the service listens on (mapped to {@code server.port})
 * @param bridgeIp the bridge's IP address; a host name fails startup
 * @param bridgeId the bridge's ID, 16 hex characters
 * @param tls the optional certificate pin
 * @param pins keys pinned to resource ids
 * @param appKeyFile the file that holds the app key, a compose secret
 */
@ConfigurationProperties("hue")
public record HueProperties(@DefaultValue("8782") int serverPort, String bridgeIp, String bridgeId,
        @DefaultValue Tls tls, @DefaultValue Pins pins,
        @DefaultValue("/run/secrets/hue.app-key") Path appKeyFile) {

    /**
     * The certificate pin, for a bridge the bundled root cannot verify.
     *
     * @param pinSha256 the SHA-256 of the bridge's public key (SPKI) in hex, or empty for none
     */
    public record Tls(String pinSha256) {
    }

    /**
     * Pins: for each kind, a key mapped to the {@code id} a resource shows in {@code GET /v1/catalogue}.
     *
     * @param rooms room key to id
     * @param zones zone key to id
     * @param scenes scene key to id
     * @param lights light key to id
     */
    public record Pins(@DefaultValue Map<String, String> rooms, @DefaultValue Map<String, String> zones,
            @DefaultValue Map<String, String> scenes, @DefaultValue Map<String, String> lights) {
    }
}
