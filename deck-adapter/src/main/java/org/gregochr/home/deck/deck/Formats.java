package org.gregochr.home.deck.deck;

import org.gregochr.home.platform.core.text.DeviceText;

/**
 * How a value is written into a Companion variable (STEP-5 5b, "Values"): booleans {@code 1}/{@code 0}, integers in
 * plain ASCII decimal, and text cleaned by the platform's {@link DeviceText} (control characters, bidirectional
 * overrides and every {@code $(} removed, then cut to 40 code points). A composed value is sanitised as a whole.
 */
public final class Formats {

    /** The most code points in a text value. */
    public static final int TEXT_MAX = 40;

    private static final int PERCENT_MAX = 100;

    private Formats() {
    }

    /**
     * Writes a boolean.
     *
     * @param value the flag
     * @return {@code 1} or {@code 0}
     */
    public static String bool(boolean value) {
        return value ? "1" : "0";
    }

    /**
     * Writes a percentage as a whole number, rounded half up and held to 0 to 100.
     *
     * @param value the percentage as the service reported it
     * @return plain ASCII digits
     */
    public static String percent(double value) {
        return Long.toString(Math.max(0, Math.min(PERCENT_MAX, Math.round(value))));
    }

    /**
     * Writes a percentage the service reported as a whole number, held to 0 to 100.
     *
     * @param value the percentage
     * @return plain ASCII digits
     */
    public static String percent(int value) {
        return Integer.toString(Math.max(0, Math.min(PERCENT_MAX, value)));
    }

    /**
     * Writes text: cleaned and cut to {@link #TEXT_MAX} code points.
     *
     * @param text the text, possibly null
     * @return the cleaned text, empty for null
     */
    public static String text(String text) {
        return DeviceText.sanitize(text, TEXT_MAX);
    }
}
