package org.gregochr.home.sonos.room;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Objects;

import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.ArtRules;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Makes the ids that stand for artwork in state and the catalogue: the HMAC-SHA-256 of the art reference, cut to 64
 * bits (16 hex characters), under a random key made at each start. The key is never configured, shown or logged,
 * so a client cannot confirm a guessed URI against an id (an unkeyed hash would let it), and ids change at a restart,
 * which is harmless since clients revalidate. An id changes when the art does.
 *
 * <p>It also holds the {@link ArtRules}, so that state and the catalogue decide from one place which references
 * have art (ADR-0032).
 */
public final class ArtIds {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALGORITHM = "HmacSHA256";
    private static final int KEY_BYTES = 32;
    private static final int ID_BYTES = 8;

    private final byte[] key;
    private final ArtRules rules;

    /**
     * Creates the ids of one key, under the shipped rules (any public host). Not for production, which always names
     * its rules, so no caller can bypass the setting or the start-up guard by leaving them out.
     *
     * @param key the secret key, copied
     * @throws NullPointerException if the key is null
     * @throws IllegalArgumentException if the key is empty
     */
    ArtIds(byte[] key) {
        this(key, ArtRules.defaults());
    }

    /**
     * Creates the ids of one key.
     *
     * @param key the secret key, copied
     * @param rules which references are art
     * @throws NullPointerException if a part is null
     * @throws IllegalArgumentException if the key is empty
     */
    public ArtIds(byte[] key, ArtRules rules) {
        if (Objects.requireNonNull(key, "key").length == 0) {
            throw new IllegalArgumentException("The key is empty");
        }
        this.key = key.clone();
        this.rules = Objects.requireNonNull(rules, "rules");
    }

    /**
     * Creates the ids of a new random key, as the service does at each start.
     *
     * @param rules which references are art
     * @return the ids
     */
    public static ArtIds random(ArtRules rules) {
        byte[] key = new byte[KEY_BYTES];
        RANDOM.nextBytes(key);
        return new ArtIds(key, rules);
    }

    /**
     * Which references are art.
     *
     * @return the rules
     */
    public ArtRules rules() {
        return rules;
    }

    /**
     * The id of a reference.
     *
     * @param reference the art reference
     * @return 16 lower-case hex characters
     * @throws NullPointerException if the reference is null
     */
    public String of(ArtRef reference) {
        byte[] digest = hmac(ALGORITHM, key, reference.uri().getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest, 0, ID_BYTES);
    }

    /**
     * Computes a keyed hash.
     *
     * @param algorithm the JCA name of the MAC
     * @param key the secret key
     * @param data what to authenticate
     * @return the whole MAC
     * @throws IllegalStateException if the platform has no such MAC or the key does not suit it
     */
    static byte[] hmac(String algorithm, byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance(algorithm);
            mac.init(new SecretKeySpec(key, algorithm));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(algorithm + " is not available", e);
        }
    }

    @Override
    public String toString() {
        return "ArtIds[redacted]";
    }
}
