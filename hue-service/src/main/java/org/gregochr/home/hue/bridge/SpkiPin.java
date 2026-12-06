package org.gregochr.home.hue.bridge;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.X509Certificate;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A pin on a leaf certificate's public key: the SHA-256 of its SubjectPublicKeyInfo. It survives the firmware
 * re-issuing the certificate with the same key.
 */
public final class SpkiPin {

    private static final Pattern SHA_256_HEX = Pattern.compile("[0-9a-f]{64}");

    private final String hex;

    private SpkiPin(String hex) {
        this.hex = hex;
    }

    /**
     * Reads a pin: 64 hex characters, colons allowed, case ignored.
     *
     * @param text the configured text
     * @return the pin
     * @throws IllegalArgumentException if the text is anything else
     */
    public static SpkiPin parse(String text) {
        String cleaned = text.replace(":", "").toLowerCase(Locale.ROOT);
        if (!SHA_256_HEX.matcher(cleaned).matches()) {
            throw new IllegalArgumentException(
                "hue.tls.pin-sha256 must be 64 hex characters (colons allowed): the SHA-256 of the certificate's"
                    + " public key");
        }
        return new SpkiPin(cleaned);
    }

    /**
     * Hashes a certificate's public key the way a pin does.
     *
     * @param certificate the certificate
     * @return 64 lower-case hex characters
     */
    public static String hashOf(X509Certificate certificate) {
        return digestHex("SHA-256", certificate.getPublicKey().getEncoded());
    }

    // The algorithm is a parameter only so a test can reach the catch below, which a JDK with SHA-256 never takes.
    static String digestHex(String algorithm, byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The JDK has no " + algorithm, e);
        }
    }

    /**
     * Says whether a certificate's key is the pinned one.
     *
     * @param certificate the certificate the bridge presented
     * @return true if its key hashes to this pin
     */
    public boolean matches(X509Certificate certificate) {
        return hex.equals(hashOf(certificate));
    }

    /**
     * Returns the pin as text.
     *
     * @return 64 lower-case hex characters
     */
    public String hex() {
        return hex;
    }
}
