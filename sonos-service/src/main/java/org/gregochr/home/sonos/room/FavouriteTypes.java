package org.gregochr.home.sonos.room;

/** What a favourite is, as a client sees it, from the UPnP class of its metadata. */
final class FavouriteTypes {

    private static final String CONTAINER = "object.container";

    private FavouriteTypes() {
    }

    /**
     * Maps a UPnP class to a type.
     *
     * @param upnpClass the class from the favourite's {@code r:resMD}, or null if it has none
     * @return radio, playlist, album, artist, track, container or other
     */
    static String of(String upnpClass) {
        if (upnpClass == null) {
            return "other";
        }
        if (upnpClass.endsWith("audioBroadcast")) {
            return "radio";
        }
        if (upnpClass.endsWith("musicTrack")) {
            return "track";
        }
        if (upnpClass.endsWith("playlistContainer")) {
            return "playlist";
        }
        if (upnpClass.endsWith("musicAlbum")) {
            return "album";
        }
        if (upnpClass.endsWith("musicArtist")) {
            return "artist";
        }
        return upnpClass.startsWith(CONTAINER) ? "container" : "other";
    }
}
