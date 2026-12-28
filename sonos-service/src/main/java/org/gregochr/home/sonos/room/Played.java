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
 * @param relayed whether that load of a station gave the player the relay's address
 */
record Played(String favourite, String streamTitle, String uri) {

    @Override
    public String toString() {
        return "Played[favourite=" + favourite + "]";
    }
}
