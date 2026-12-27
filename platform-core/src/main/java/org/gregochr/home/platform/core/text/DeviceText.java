package org.gregochr.home.platform.core.text;

/**
 * Cleans text that came from a device (a track title, an artist, a name) before it enters state, because the
 * state ends up in Companion variables, button text and logs.
 */
public final class DeviceText {

    private static final String COMMAND_SUBSTITUTION = "$(";

    private DeviceText() {
    }

    /**
     * Strips control characters, surrogates without their pair, bidirectional overrides and isolates, and every
     * {@code $(} sequence (Companion expands it inside variable values), then cuts the result to at most
     * {@code maxLength} code points, never splitting a surrogate pair.
     *
     * @param text the device's text; null is treated as empty
     * @param maxLength the most code points to keep, zero or more
     * @return the cleaned text, never null
     * @throws IllegalArgumentException if {@code maxLength} is negative
     */
    public static String sanitize(String text, int maxLength) {
        if (maxLength < 0) {
            throw new IllegalArgumentException("maxLength must not be negative: " + maxLength);
        }
        if (text == null) {
            return "";
        }
        StringBuilder kept = new StringBuilder(text.length());
        // One pass, with the output as a stack: removing a "$(" can join the characters around it into a new one
        // ("$$((" becomes "$("), which is just the next "$(" at the end of what has been kept so far.
        text.codePoints().filter(codePoint -> !isStripped(codePoint)).forEach(codePoint -> {
            kept.appendCodePoint(codePoint);
            if (endsWithCommandSubstitution(kept)) {
                kept.setLength(kept.length() - COMMAND_SUBSTITUTION.length());
            }
        });
        if (kept.codePointCount(0, kept.length()) > maxLength) {
            kept.setLength(kept.offsetByCodePoints(0, maxLength));
        }
        return kept.toString();
    }

    private static boolean endsWithCommandSubstitution(StringBuilder kept) {
        int length = kept.length();
        return length >= COMMAND_SUBSTITUTION.length()
            && kept.charAt(length - 2) == COMMAND_SUBSTITUTION.charAt(0)
            && kept.charAt(length - 1) == COMMAND_SUBSTITUTION.charAt(1);
    }

    private static boolean isStripped(int codePoint) {
        int type = Character.getType(codePoint);
        // A pair is read as one code point of its own, so what is a surrogate here has no pair.
        return type == Character.CONTROL || type == Character.SURROGATE || isBidiControl(codePoint);
    }

    private static boolean isBidiControl(int codePoint) {
        return codePoint == 0x061C
            || codePoint == 0x200E
            || codePoint == 0x200F
            || codePoint >= 0x202A && codePoint <= 0x202E
            || codePoint >= 0x2066 && codePoint <= 0x2069;
    }
}
