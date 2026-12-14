package org.gregochr.home.sonos.device;

import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The path and query to fetch from an outside host (ADR-0032). A value has passed every path rule, so the request
 * line built from it holds no CR, LF, space or other separator. The path part has no dot segment and no encoded
 * {@code .}, {@code /} or {@code \}; the query may hold {@code %2F}, which the Sonos image service needs. It is
 * never shown: it can carry a token.
 *
 * @param value the path, starting with {@code /}, then its query if it has one
 */
public record OutsidePath(String value) {

    /** The longest path and query, in characters. */
    public static final int MAX_LENGTH = 2_048;

    private static final Pattern ENCODED_SEPARATOR = Pattern.compile("%(?:2[eEfF]|5[cC])");

    /**
     * Checks the path against the rules.
     *
     * @throws NullPointerException if the value is null
     * @throws IllegalArgumentException if the value breaks a path rule
     */
    public OutsidePath {
        Objects.requireNonNull(value, "value");
        if (!acceptable(value)) {
            throw new IllegalArgumentException("Not an outside path");
        }
    }

    /**
     * Applies the path rules to a path and query.
     *
     * @param value the raw path and query
     * @return the path, or empty if a rule refuses it
     */
    public static Optional<OutsidePath> parse(String value) {
        return value != null && acceptable(value) ? Optional.of(new OutsidePath(value)) : Optional.empty();
    }

    private static boolean acceptable(String value) {
        if (value.length() > MAX_LENGTH || !value.startsWith("/") || !ArtShape.onlyUriCharacters(value)) {
            return false;
        }
        int query = value.indexOf('?');
        String path = query < 0 ? value : value.substring(0, query);
        return !ArtShape.hasDotSegment(path) && !ENCODED_SEPARATOR.matcher(path).find();
    }

    @Override
    public String toString() {
        return "OutsidePath[redacted]";
    }
}
