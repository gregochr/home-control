package org.gregochr.home.sonos.room;

import java.util.regex.Pattern;

import org.gregochr.home.sonos.device.Track;

/**
 * Keeps a stream's address out of a room's state. A speaker playing a plain radio stream often reports the stream's
 * URL, or its path, as the track title, and a URL can carry a token. A track text that is, or contains, the URI of
 * the stream this service played, or that looks like a URL with a scheme, is dropped. Pure.
 */
final class TrackLeaks {

    private static final Pattern URL = Pattern.compile("[a-zA-Z][a-zA-Z0-9+.-]*://\\S");
    private static final String SCHEME_END = "://";

    private TrackLeaks() {
    }

    /**
     * The track without the texts that would show a stream's address.
     *
     * @param track what the speaker reported, or null
     * @param played what this service last played on the coordinator, or null
     * @return the cleaned track, or null if nothing is left of it
     */
    static Track clean(Track track, Played played) {
        if (track == null) {
            return null;
        }
        Track cleaned = new Track(text(track.title(), played), text(track.artist(), played),
            text(track.album(), played));
        return cleaned.title() == null && cleaned.artist() == null && cleaned.album() == null ? null : cleaned;
    }

    private static String text(String text, Played played) {
        if (text == null || URL.matcher(text).find() || showsPlayed(text, played)) {
            return null;
        }
        return text;
    }

    private static boolean showsPlayed(String text, Played played) {
        if (played == null) {
            return false;
        }
        String uri = played.uri();
        int scheme = uri.indexOf(SCHEME_END);
        String rest = scheme < 0 ? "" : uri.substring(scheme + SCHEME_END.length());
        return text.contains(uri) || !rest.isEmpty() && text.contains(rest);
    }
}
