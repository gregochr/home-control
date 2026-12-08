package org.gregochr.home.sonos.room;

import java.util.Locale;

/**
 * A stream's address as the parts of it a speaker might show in place of a track title: the whole URI, what follows
 * its scheme (a speaker often drops the scheme), the host, the path and query that follow the host, and the query.
 * Every comparison ignores case. Pure.
 *
 * @param uri the whole URI, lower case
 * @param rest what follows {@code ://}, or empty if there is no such separator
 * @param host the host and port, without any credentials, or empty
 * @param tail the path and query that follow the host, or empty
 * @param query what follows the first {@code ?}, or empty
 */
record StreamAddress(String uri, String rest, String host, String tail, String query) {

    private static final String SCHEME_END = "://";
    private static final String ADDRESS_MARKS = "/?=&";
    private static final int MIN_FRAGMENT = 4;

    /**
     * Splits a URI into the parts that must not be shown.
     *
     * @param uri what a speaker is loaded with
     * @return its parts
     */
    static StreamAddress of(String uri) {
        String lower = uri.toLowerCase(Locale.ROOT);
        int scheme = lower.indexOf(SCHEME_END);
        String rest = scheme < 0 ? "" : lower.substring(scheme + SCHEME_END.length());
        int hostEnd = firstOf(rest, "/?#");
        String host = rest.substring(rest.lastIndexOf('@', hostEnd) + 1, hostEnd);
        String tail = rest.substring(hostEnd);
        int question = rest.indexOf('?');
        String query = question < 0 ? "" : rest.substring(question + 1);
        return new StreamAddress(lower, rest, host, tail, query);
    }

    /**
     * Tells whether a text shows the address or any part of it that is more than a couple of characters: the whole
     * URI, what follows its scheme, its host, its path and query, its query, a piece of the address that has a path
     * or query mark in it, or a trailing piece of its host that has a dot in it.
     *
     * @param text a track text
     * @return true if the text must not be shown
     */
    boolean shownBy(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        return containsAny(lower) || isFragmentOfRest(lower.strip()) || isHostSuffix(lower.strip());
    }

    private boolean containsAny(String lower) {
        return lower.contains(uri) || has(lower, rest) || hasHost(lower) || hasTail(lower) || hasQuery(lower);
    }

    private static boolean has(String lower, String part) {
        return !part.isEmpty() && lower.contains(part);
    }

    /** A host with no dot (a bare name on a local network) is too common a word to hide. */
    private boolean hasHost(String lower) {
        return host.indexOf('.') > 0 && lower.contains(host);
    }

    private boolean hasTail(String lower) {
        return tail.length() >= MIN_FRAGMENT && lower.contains(tail);
    }

    private boolean hasQuery(String lower) {
        return query.length() >= MIN_FRAGMENT && lower.contains(query);
    }

    private boolean isFragmentOfRest(String stripped) {
        return stripped.length() >= MIN_FRAGMENT && rest.contains(stripped) && firstOf(stripped, ADDRESS_MARKS)
            < stripped.length();
    }

    private boolean isHostSuffix(String stripped) {
        return stripped.indexOf('.') > 0 && !host.isEmpty() && (host.equals(stripped) || host.endsWith("." + stripped));
    }

    /** The index of the first of the characters in the text, or the text's length if none is there. */
    private static int firstOf(String text, String characters) {
        for (int i = 0; i < text.length(); i++) {
            if (characters.indexOf(text.charAt(i)) >= 0) {
                return i;
            }
        }
        return text.length();
    }
}
