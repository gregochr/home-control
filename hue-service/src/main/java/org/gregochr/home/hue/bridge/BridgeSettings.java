package org.gregochr.home.hue.bridge;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The bridge properties that the client needs, with their rules (STEP-3, "Configuration"): the bridge address is
 * an IP literal and never a host name, the bridge ID is 16 hex characters, and the pin, if any, is a SHA-256.
 * A bad value fails startup with a message that names the property.
 */
public final class BridgeSettings {

    private static final String OCTET = "(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)";
    private static final Pattern IPV4 = Pattern.compile(OCTET + "(\\." + OCTET + "){3}");
    private static final Pattern IPV6_CHARACTERS = Pattern.compile("[0-9A-Fa-f:.]+");
    private static final Pattern BRIDGE_ID = Pattern.compile("[0-9a-f]{16}");

    private final String bridgeIp;
    private final String bridgeId;
    private final SpkiPin pin;

    private BridgeSettings(String bridgeIp, String bridgeId, SpkiPin pin) {
        this.bridgeIp = bridgeIp;
        this.bridgeId = bridgeId;
        this.pin = pin;
    }

    /**
     * Checks the properties and builds the settings.
     *
     * @param bridgeIp {@code hue.bridge-ip}: an IP literal, not a host name
     * @param bridgeId {@code hue.bridge-id}: 16 hex characters, case ignored
     * @param pinSha256 {@code hue.tls.pin-sha256}: null or blank for none, else a SHA-256 in hex
     * @return the settings
     * @throws IllegalArgumentException if a value breaks its rule
     */
    public static BridgeSettings of(String bridgeIp, String bridgeId, String pinSha256) {
        if (bridgeIp == null || !isIpLiteral(bridgeIp)) {
            throw new IllegalArgumentException("hue.bridge-ip must be an IP address, not a host name");
        }
        String id = bridgeId == null ? "" : bridgeId.toLowerCase(Locale.ROOT);
        if (!BRIDGE_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("hue.bridge-id must be 16 hex characters");
        }
        SpkiPin parsed = pinSha256 == null || pinSha256.isBlank() ? null : SpkiPin.parse(pinSha256);
        return new BridgeSettings(bridgeIp, id, parsed);
    }

    private static boolean isIpLiteral(String text) {
        if (IPV4.matcher(text).matches()) {
            return true;
        }
        if (text.indexOf(':') < 0 || !IPV6_CHARACTERS.matcher(text).matches()) {
            return false;
        }
        try {
            // A text with a colon is parsed as an IPv6 literal; the JDK never asks DNS about it.
            InetAddress.getByName(text);
            return true;
        } catch (UnknownHostException e) {
            return false;
        }
    }

    /**
     * Returns the bridge's address.
     *
     * @return an IP literal
     */
    public String bridgeIp() {
        return bridgeIp;
    }

    /**
     * Returns the bridge's ID.
     *
     * @return 16 lower-case hex characters
     */
    public String bridgeId() {
        return bridgeId;
    }

    /**
     * Returns the configured pin.
     *
     * @return the pin, or empty when the bundled root is used
     */
    public Optional<SpkiPin> pin() {
        return Optional.ofNullable(pin);
    }
}
