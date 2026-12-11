package org.gregochr.home.sonos.device;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The shape rules for an art reference (STEP-8, "The fetch rules"). They are pure and say only whether a reference
 * can ever be fetched, so the state projector and the favourites cache use them to give a reference that never can
 * a null id, and the art endpoints use them again before a fetch. Where the reference may be fetched from (the
 * subnet, the tailnet, the endpoint policy) is decided at fetch time, below the {@code art} layer.
 *
 * <p>A reference is one of:
 * <ul>
 *   <li>a speaker-relative path: one leading {@code /}, the prefix {@code /getaa?}, URI characters only (no space,
 *       backslash, {@code #}, {@code ;} or control character), no dot segment, no encoded {@code .} {@code /} or
 *       {@code \}, at most 2,048 characters;
 *   <li>an {@code http} URL whose host is a strict dotted-quad IPv4 literal (four decimal octets with no leading
 *       zeros, never a name, so no DNS), with no user-info and no fragment, and whose path and query pass the rules
 *       above. Anything else, {@code https} and {@code file:} included, is no art.
 * </ul>
 */
public final class ArtShape {

    /** The one path prefix a speaker's art may have. */
    public static final String PREFIX = "/getaa?";

    /** The longest path and query, in characters. */
    public static final int MAX_LENGTH = 2_048;

    private static final Pattern AUTHORITY = Pattern.compile(
        "((?:0|[1-9][0-9]{0,2})(?:\\.(?:0|[1-9][0-9]{0,2})){3})(?::([0-9]{1,5}))?");
    private static final Pattern ENCODED_SEPARATOR = Pattern.compile("%(?:2[eEfF]|5[cC])");
    private static final String UNRESERVED_AND_DELIMITERS = "-._~!$&'()*+,=:@/?";
    private static final int OCTET_MAX = 255;
    private static final int PORT_MAX = 65_535;
    private static final int HEX_DIGITS_AFTER_PERCENT = 2;

    /** What a reference names: a path on whichever speaker is asked, or a path on one named speaker. */
    public sealed interface Target permits Relative, Absolute {

        /**
         * The path and query to fetch.
         *
         * @return the path
         */
        ArtPath path();
    }

    /**
     * A path on a speaker the service chooses.
     *
     * @param path the path
     */
    public record Relative(ArtPath path) implements Target {
    }

    /**
     * A path on the one speaker whose address is the URL's authority.
     *
     * @param authority the URL's raw authority: a dotted-quad address, and the port if it had one
     * @param path the path and query
     */
    public record Absolute(String authority, ArtPath path) implements Target {

        @Override
        public String toString() {
            return "Absolute[redacted]";
        }
    }

    private ArtShape() {
    }

    /**
     * Applies the shape rules to a reference.
     *
     * @param uri the {@code upnp:albumArtURI}, or null
     * @return what it names, or empty if it can never be fetched
     */
    public static Optional<Target> parse(String uri) {
        if (uri == null) {
            return Optional.empty();
        }
        if (uri.startsWith("/")) {
            return path(uri).map(Relative::new);
        }
        return absolute(uri);
    }

    /**
     * Applies the path rules to a path and query.
     *
     * @param value the path and query
     * @return the path, or empty if it breaks a rule
     */
    public static Optional<ArtPath> path(String value) {
        return value != null && acceptablePath(value) ? Optional.of(new ArtPath(value)) : Optional.empty();
    }

    /**
     * Tells whether a string passes the path rules.
     *
     * @param value the path and query
     * @return true if it may be fetched
     */
    static boolean acceptablePath(String value) {
        return value.length() <= MAX_LENGTH && value.startsWith(PREFIX) && onlyUriCharacters(value)
            && !hasDotSegment(value) && !ENCODED_SEPARATOR.matcher(value).find();
    }

    private static boolean onlyUriCharacters(String value) {
        for (int at = 0; at < value.length(); at++) {
            char character = value.charAt(at);
            if (character == '%') {
                if (!hexAfter(value, at)) {
                    return false;
                }
            } else if (!isLetterOrDigit(character) && UNRESERVED_AND_DELIMITERS.indexOf(character) < 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean isLetterOrDigit(char character) {
        return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z'
            || character >= '0' && character <= '9';
    }

    private static boolean hexAfter(String value, int percent) {
        if (percent + HEX_DIGITS_AFTER_PERCENT >= value.length()) {
            return false;
        }
        for (int offset = 1; offset <= HEX_DIGITS_AFTER_PERCENT; offset++) {
            char character = value.charAt(percent + offset);
            boolean hex = character >= '0' && character <= '9' || character >= 'a' && character <= 'f'
                || character >= 'A' && character <= 'F';
            if (!hex) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasDotSegment(String value) {
        for (String segment : value.split("/", -1)) {
            if (".".equals(segment) || "..".equals(segment)) {
                return true;
            }
        }
        return false;
    }

    private static Optional<Target> absolute(String text) {
        URI uri;
        try {
            uri = URI.create(text);
        } catch (IllegalArgumentException e) {
            // Not a URI at all: it is no art.
            return Optional.empty();
        }
        if (!"http".equals(lower(uri.getScheme())) || uri.getRawUserInfo() != null || uri.getRawFragment() != null
            || uri.getRawAuthority() == null || !dottedQuad(uri.getRawAuthority())) {
            return Optional.empty();
        }
        String rawPath = uri.getRawPath() == null ? "" : uri.getRawPath();
        String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
        return path(rawPath + query).map(path -> new Absolute(uri.getRawAuthority(), path));
    }

    private static String lower(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT);
    }

    private static boolean dottedQuad(String authority) {
        Matcher matcher = AUTHORITY.matcher(authority);
        if (!matcher.matches()) {
            return false;
        }
        for (String octet : matcher.group(1).split("\\.")) {
            if (Integer.parseInt(octet) > OCTET_MAX) {
                return false;
            }
        }
        return matcher.group(2) == null || Integer.parseInt(matcher.group(2)) <= PORT_MAX;
    }
}
