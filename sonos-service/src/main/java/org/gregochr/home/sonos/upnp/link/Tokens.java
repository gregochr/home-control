package org.gregochr.home.sonos.upnp.link;

import java.security.SecureRandom;
import java.util.HexFormat;

/** Callback tokens: 32 random hex characters from {@link SecureRandom}, new for every SUBSCRIBE. */
final class Tokens {

    private static final int TOKEN_BYTES = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    private Tokens() {
    }

    static String next() {
        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
