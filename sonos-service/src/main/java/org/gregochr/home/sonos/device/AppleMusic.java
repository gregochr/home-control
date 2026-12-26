package org.gregochr.home.sonos.device;

import org.gregochr.home.platform.core.media.MusicItem;

/**
 * How a speaker is told to play an Apple Music item over its local interface (docs/STEP-12.md section 1). The
 * account is the one added in the Sonos app; no password or token is held here.
 *
 * <p>Every constant of the table comes from SoCo's ShareLink plugin and is unofficial: none has yet been proven on
 * this hardware, which probe 12.0 has still to do.
 */
public final class AppleMusic {

    // From SoCo, still to be confirmed by probe 12.0: Sonos's service type for Apple Music (its service id 204,
    // times 256, plus 7), as the descriptor other clients send with such an item.
    private static final String DESCRIPTOR = "SA_RINCON52231_X_#Svc52231-0-Token";

    private AppleMusic() {
    }

    /**
     * What goes into {@code AddURIToQueue} for one item.
     *
     * @param uri the {@code EnqueuedURI}
     * @param itemId the id of the DIDL item
     * @param upnpClass its {@code upnp:class}
     * @param descriptor the text of its {@code desc} element
     */
    public record Entry(String uri, String itemId, String upnpClass, String descriptor) {

        @Override
        public String toString() {
            return "Entry[upnpClass=" + upnpClass + "]";
        }
    }

    /**
     * The table: how an item is queued. From SoCo, still to be confirmed by probe 12.0.
     *
     * @param item the item
     * @return what is sent for it
     */
    public static Entry entry(MusicItem item) {
        String id = item.id();
        return switch (item.type()) {
            case ALBUM -> new Entry("x-rincon-cpcontainer:1004206calbum%3a" + id, "00040000album%3a" + id,
                "object.container.album.musicAlbum", DESCRIPTOR);
            case PLAYLIST -> new Entry("x-rincon-cpcontainer:1006206cplaylist%3a" + id, "1006206cplaylist%3a" + id,
                "object.container.playlistContainer", DESCRIPTOR);
            case TRACK -> new Entry("song%3a" + id, "10032020song%3a" + id, "object.item.audioItem.musicTrack",
                DESCRIPTOR);
        };
    }
}
