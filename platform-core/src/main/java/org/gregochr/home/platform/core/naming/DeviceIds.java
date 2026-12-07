package org.gregochr.home.platform.core.naming;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * The opaque {@code id} a resource shows in state and in the catalogue: the first 16 hex characters of SHA-256 over
 * a service's prefix (such as {@code "hue:"}) and the device's own id. A device's raw id is never shown (PLAN 3.5),
 * and a pin names this id.
 */
public final class DeviceIds {

    /** The number of hex characters in an id. */
    public static final int LENGTH = 16;

    private static final Pattern FORMAT = Pattern.compile("[0-9a-f]{" + LENGTH + "}");

    private DeviceIds() {
    }

    /**
     * Hashes a device's own id.
     *
     * @param prefix the service's prefix, such as {@code "hue:"}, which keeps two services' ids apart
     * @param raw the device's own id
     * @return 16 lower-case hex characters
     */
    public static String of(String prefix, String raw) {
        return hash("SHA-256", prefix, raw);
    }

    static String hash(String algorithm, String prefix, String raw) {
        try {
            byte[] input = (prefix + raw).getBytes(StandardCharsets.UTF_8);
            byte[] digest = MessageDigest.getInstance(algorithm).digest(input);
            return HexFormat.of().formatHex(digest, 0, LENGTH / 2);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(algorithm + " is not available", e);
        }
    }

    /**
     * Tells whether a text is a well-formed id (16 lower-case hex characters).
     *
     * @param text the candidate
     * @return true if it is
     */
    public static boolean isValid(String text) {
        return text != null && FORMAT.matcher(text).matches();
    }
}
