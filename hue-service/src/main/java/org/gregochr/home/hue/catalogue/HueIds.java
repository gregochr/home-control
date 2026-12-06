package org.gregochr.home.hue.catalogue;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * The opaque {@code id} a resource shows in state and in the catalogue: the first 16 hex characters of SHA-256 over
 * {@code "hue:"} and the Hue resource id. The raw Hue UUID is never shown (PLAN 3.5), and a pin names this id.
 */
public final class HueIds {

    /** The number of hex characters in an id. */
    public static final int LENGTH = 16;

    private static final String PREFIX = "hue:";
    private static final Pattern FORMAT = Pattern.compile("[0-9a-f]{" + LENGTH + "}");

    private HueIds() {
    }

    /**
     * Hashes a Hue resource id.
     *
     * @param hueId the bridge's id for the resource
     * @return 16 lower-case hex characters
     */
    public static String of(String hueId) {
        return hash("SHA-256", hueId);
    }

    static String hash(String algorithm, String hueId) {
        try {
            byte[] input = (PREFIX + hueId).getBytes(StandardCharsets.UTF_8);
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
