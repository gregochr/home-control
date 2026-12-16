package org.gregochr.home.sonos.device;

import java.net.URI;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Turns the {@code Location} an outside host answered with into the absolute URL to hand to
 * {@link ArtRules#outside(String)}, which alone decides whether it may be fetched (ADR-0034). The raw value is
 * checked first, because {@link URI} resolution normalises {@code ../} away and mishandles a reference that is only a
 * query: it has only URI characters (so no space, backslash, {@code #}, control character or non-ASCII), is not empty,
 * is at most {@link #MAX_LENGTH} characters, and its path part has no dot segment and no encoded {@code .}, {@code /}
 * or {@code \}. It then resolves against the URL of the request that was redirected, so a relative reference means
 * the same host. Nothing here throws, and nothing of the value is kept in a message.
 */
public final class ArtRedirects {

    /** The longest {@code Location} accepted: a path and query at the outside limit, and room for an authority. */
    public static final int MAX_LENGTH = OutsidePath.MAX_LENGTH + 352;

    private static final Pattern ENCODED_SEPARATOR = Pattern.compile("%(?:2[eEfF]|5[cC])");

    private ArtRedirects() {
    }

    /**
     * Resolves a {@code Location} against the request it answers.
     *
     * @param from the target that was redirected
     * @param location the raw {@code Location} header value
     * @return the absolute URL to judge, or empty if the value breaks a raw rule or cannot be resolved
     */
    public static Optional<String> resolve(OutsideTarget from, String location) {
        if (!acceptable(location)) {
            return Optional.empty();
        }
        try {
            URI base = URI.create("https://" + from.host().name() + from.path().value());
            return Optional.of(base.resolve(URI.create(location)).toASCIIString());
        } catch (RuntimeException e) {
            // A malformed value is no redirect; its text goes nowhere.
            return Optional.empty();
        }
    }

    private static boolean acceptable(String location) {
        if (location.isEmpty() || location.length() > MAX_LENGTH || location.charAt(0) == '?'
            || !ArtShape.onlyUriCharacters(location)) {
            return false;
        }
        int query = location.indexOf('?');
        String path = query < 0 ? location : location.substring(0, query);
        return !ArtShape.hasDotSegment(path) && !ENCODED_SEPARATOR.matcher(path).find();
    }
}
