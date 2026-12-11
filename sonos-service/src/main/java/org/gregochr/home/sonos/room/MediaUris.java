package org.gregochr.home.sonos.room;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * Tells whether two media URIs name the same thing. A speaker rewrites the {@code flags} of an {@code x-sonosapi-*}
 * URI when it loads it (the favourites browse says {@code flags=8292}, the speaker reports {@code flags=40}), and
 * {@code sn} is the account serial, so those two parameters are ignored for those URIs; the rest, {@code sid}
 * included, must match, in any order. Every other URI is compared exactly. Pure; nothing is URL-decoded.
 */
final class MediaUris {

    private static final String SCHEME_PREFIX = "x-sonosapi-";
    private static final Set<String> IGNORED = Set.of("flags", "sn");

    private MediaUris() {
    }

    /**
     * Whether two URIs are the same media.
     *
     * @param first a URI, or null
     * @param second a URI, or null
     * @return true if both are present, not blank, and equal, or are the same {@code x-sonosapi-*} URI up to the
     *     ignored parameters
     */
    static boolean same(String first, String second) {
        if (first == null || second == null || first.isBlank() || second.isBlank()) {
            return false;
        }
        if (first.equals(second)) {
            return true;
        }
        String scheme = scheme(first);
        if (scheme == null || !scheme.startsWith(SCHEME_PREFIX) || !scheme.equals(scheme(second))) {
            return false;
        }
        return before(first).equals(before(second)) && parameters(first).equals(parameters(second));
    }

    private static String scheme(String uri) {
        int colon = uri.indexOf(':');
        return colon < 0 ? null : uri.substring(0, colon);
    }

    private static String before(String uri) {
        int query = uri.indexOf('?');
        return query < 0 ? uri : uri.substring(0, query);
    }

    /** The query's parameters without the ignored ones, as {@code name=value} texts in a fixed order. */
    private static List<String> parameters(String uri) {
        int query = uri.indexOf('?');
        if (query < 0) {
            return List.of();
        }
        return Arrays.stream(uri.substring(query + 1).split("&", -1))
            .map(MediaUris::normalised)
            .filter(parameter -> !IGNORED.contains(name(parameter)))
            .sorted()
            .toList();
    }

    private static String normalised(String parameter) {
        return parameter.indexOf('=') < 0 ? parameter + "=" : parameter;
    }

    private static String name(String parameter) {
        return parameter.substring(0, parameter.indexOf('='));
    }
}
