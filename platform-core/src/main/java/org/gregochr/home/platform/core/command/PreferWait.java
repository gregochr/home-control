package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Reads the {@code wait} preference of RFC 7240 {@code Prefer} headers.
 */
public final class PreferWait {

    /** The longest a request may wait. */
    public static final Duration MAX_WAIT = Duration.ofSeconds(10);

    private static final Pattern SECONDS = Pattern.compile("\\d{1,9}");

    private PreferWait() {
    }

    /**
     * Finds the wait a caller asked for. Handles several header lines, comma-separated lists, case-insensitive
     * names and quoted values. The first valid {@code wait} wins; anything invalid (a negative, fractional or
     * non-numeric value, an empty one) is ignored; values above 10 s are capped; {@code wait=0} means no wait.
     *
     * @param preferHeaders the values of all {@code Prefer} header lines, or null
     * @return how long to wait, or empty if the caller wants no wait
     */
    public static Optional<Duration> parse(List<String> preferHeaders) {
        if (preferHeaders == null) {
            return Optional.empty();
        }
        for (String header : preferHeaders) {
            if (header == null) {
                continue;
            }
            for (String preference : splitOutsideQuotes(header, ',')) {
                Optional<Duration> wait = waitOf(preference);
                if (wait.isPresent()) {
                    return wait.get().isZero() ? Optional.empty() : wait;
                }
            }
        }
        return Optional.empty();
    }

    private static Optional<Duration> waitOf(String preference) {
        String main = splitOutsideQuotes(preference, ';').getFirst();
        int equals = main.indexOf('=');
        if (equals < 0 || !"wait".equalsIgnoreCase(main.substring(0, equals).trim())) {
            return Optional.empty();
        }
        String value = unquote(main.substring(equals + 1).trim());
        if (!SECONDS.matcher(value).matches()) {
            return Optional.empty();
        }
        Duration requested = Duration.ofSeconds(Long.parseLong(value));
        return Optional.of(requested.compareTo(MAX_WAIT) > 0 ? MAX_WAIT : requested);
    }

    private static String unquote(String value) {
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    private static List<String> splitOutsideQuotes(String text, char separator) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            }
            if (c == separator && !quoted) {
                parts.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        parts.add(current.toString());
        return parts;
    }
}
