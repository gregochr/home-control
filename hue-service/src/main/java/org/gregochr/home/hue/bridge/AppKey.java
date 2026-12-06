package org.gregochr.home.hue.bridge;

import java.util.Objects;

/** The Hue application key. Its {@code toString()} never shows the value, so a log line cannot leak it. */
public final class AppKey {

    private final String value;

    /**
     * Wraps a key.
     *
     * @param value the key
     */
    public AppKey(String value) {
        this.value = Objects.requireNonNull(value, "value");
    }

    /**
     * Returns the key, for the one place that sends it (the request header).
     *
     * @return the key
     */
    public String value() {
        return value;
    }

    @Override
    public String toString() {
        return "[redacted]";
    }
}
