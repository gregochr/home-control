package org.gregochr.home.sonos.room;

/**
 * What this service last played on a coordinator: a favourite's alias or a stream's title, with the media URI the
 * speaker should then report (a favourite's own URI, even when it was queued). A room's state names the favourite or
 * the stream only while the coordinator's media URI is still that one. The URI can carry a music-service token, so it
 * never appears in {@link #toString()}.
 *
 * @param favourite the favourite's key, or null for a stream
 * @param streamTitle the stream's title, or null for a favourite
 * @param uri the media URI that was played
 * @param station whether a station was played by its number, which names no favourite however equal the address
 */
record Played(String favourite, String streamTitle, String uri, boolean station) {

    /** A favourite or a stream. */
    Played(String favourite, String streamTitle, String uri) {
        this(favourite, streamTitle, uri, false);
    }

    @Override
    public String toString() {
        return "Played[favourite=" + favourite + "]";
    }
}
