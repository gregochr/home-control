package org.gregochr.home.sonos.command;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.gregochr.home.sonos.relay.StationAddress;

/** The web address a speaker's track URI is, or wraps, such as {@code aac://https://host/path}. */
final class TrackAddress {

    private static final Pattern WRAPPED =
        Pattern.compile("^(?:[a-z0-9+.-]+://)?(https?://.+)$", Pattern.CASE_INSENSITIVE);

    private TrackAddress() {
    }

    /** The station's address, or empty if the URI is null or names no web address. */
    static Optional<StationAddress> of(String trackUri) {
        if (trackUri == null) {
            return Optional.empty();
        }
        Matcher matcher = WRAPPED.matcher(trackUri);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        String url = matcher.group(1);
        int colon = url.indexOf(':');
        return Optional.of(new StationAddress(url.substring(0, colon).toLowerCase(Locale.ROOT) + url.substring(colon)));
    }
}
