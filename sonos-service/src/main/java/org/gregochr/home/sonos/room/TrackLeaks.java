package org.gregochr.home.sonos.room;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.gregochr.home.sonos.device.Track;

/**
 * Keeps a stream's address out of a room's state. A speaker playing a plain radio stream often reports the stream's
 * URL, or its path, as the track title, and a URL can carry a token. It does so as soon as the stream is loaded,
 * before the play has succeeded (or when it fails), so the texts are checked against the URI the speaker reports it
 * is loaded with as well as against the URI this service last played, with or without the scheme. A track text that
 * shows either, in whole or in a recognisable part, or that looks like a URL with a scheme, is dropped. Pure.
 */
final class TrackLeaks {

    private static final Pattern URL = Pattern.compile("[a-zA-Z][a-zA-Z0-9+.-]*://\\S");

    private TrackLeaks() {
    }

    /**
     * The track without the texts that would show a stream's address.
     *
     * @param track what the speaker reported, or null
     * @param played what this service last played on the coordinator, or null
     * @param loaded the URI the speaker reports it is loaded with, or null
     * @return the cleaned track, or null if nothing is left of it
     */
    static Track clean(Track track, Played played, String loaded) {
        if (track == null) {
            return null;
        }
        List<StreamAddress> addresses = addresses(played, loaded);
        Track cleaned = new Track(text(track.title(), addresses), text(track.artist(), addresses),
            text(track.album(), addresses));
        return cleaned.title() == null && cleaned.artist() == null && cleaned.album() == null ? null : cleaned;
    }

    private static List<StreamAddress> addresses(Played played, String loaded) {
        List<StreamAddress> addresses = new ArrayList<>();
        if (played != null && !played.uri().isBlank()) {
            addresses.add(StreamAddress.of(played.uri()));
        }
        if (loaded != null && !loaded.isBlank()) {
            addresses.add(StreamAddress.of(loaded));
        }
        return addresses;
    }

    private static String text(String text, List<StreamAddress> addresses) {
        if (text == null || URL.matcher(text).find() || addresses.stream().anyMatch(address -> address.shownBy(text))) {
            return null;
        }
        return text;
    }
}
