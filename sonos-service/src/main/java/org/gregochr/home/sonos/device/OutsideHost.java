package org.gregochr.home.sonos.device;

import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A host name that outside art may be fetched from (ADR-0032). A value has passed every host rule, so a numeric or
 * IP-literal form, a one-label name, a trailing dot and the local-only suffixes can never be held. The name is
 * ASCII and lower case; it is never shown, since art URLs can carry tokens.
 *
 * @param name the lower-case ASCII name
 */
public record OutsideHost(String name) {

    private static final int MAX_NAME = 253;
    private static final int MAX_LABEL = 63;
    private static final int ASCII_LIMIT = 128;
    private static final int CASE_OFFSET = 'a' - 'A';
    private static final Pattern LABEL = Pattern.compile("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?");
    private static final Pattern ALPHABETIC = Pattern.compile("[a-z]+");
    private static final Pattern PUNYCODE = Pattern.compile("xn--[a-z0-9-]*[a-z0-9]");
    private static final String[] LOCAL_ONLY = {"localhost", "local", "home.arpa", "internal", "ts.net"};

    /**
     * Checks and lower-cases the name.
     *
     * @throws NullPointerException if the name is null
     * @throws IllegalArgumentException if the name breaks a host rule
     */
    public OutsideHost {
        Objects.requireNonNull(name, "name");
        String lowered = lowerAscii(name);
        if (lowered == null || !acceptable(lowered)) {
            throw new IllegalArgumentException("Not an outside host");
        }
        name = lowered;
    }

    /**
     * Applies the host rules to text.
     *
     * @param text the host as written, in any case
     * @return the host, or empty if a rule refuses it
     */
    public static Optional<OutsideHost> parse(String text) {
        String lowered = text == null ? null : lowerAscii(text);
        return lowered != null && acceptable(lowered) ? Optional.of(new OutsideHost(lowered)) : Optional.empty();
    }

    /** Lower-cases ASCII letters only, or returns null if any character is not ASCII (no Unicode case folding). */
    private static String lowerAscii(String text) {
        StringBuilder lowered = new StringBuilder(text.length());
        for (int at = 0; at < text.length(); at++) {
            char character = text.charAt(at);
            if (character >= ASCII_LIMIT) {
                return null;
            }
            lowered.append(character >= 'A' && character <= 'Z' ? (char) (character + CASE_OFFSET) : character);
        }
        return lowered.toString();
    }

    private static boolean acceptable(String lowered) {
        if (lowered.length() > MAX_NAME || localOnly(lowered)) {
            return false;
        }
        String[] labels = lowered.split("\\.", -1);
        if (labels.length < 2) {
            return false;
        }
        for (String label : labels) {
            if (label.length() > MAX_LABEL || !LABEL.matcher(label).matches()) {
                return false;
            }
        }
        String last = labels[labels.length - 1];
        return ALPHABETIC.matcher(last).matches() || PUNYCODE.matcher(last).matches();
    }

    private static boolean localOnly(String lowered) {
        for (String suffix : LOCAL_ONLY) {
            if (lowered.equals(suffix) || lowered.endsWith("." + suffix)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String toString() {
        return "OutsideHost[redacted]";
    }
}
