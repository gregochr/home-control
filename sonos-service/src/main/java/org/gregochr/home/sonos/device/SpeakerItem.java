package org.gregochr.home.sonos.device;

import org.gregochr.home.platform.core.media.MusicItem;

/**
 * What goes into {@code AddURIToQueue} for one music item.
 *
 * @param uri the {@code EnqueuedURI}
 * @param itemId the id of the DIDL item
 * @param upnpClass its {@code upnp:class}
 * @param descriptor the text of its {@code desc} element
 */
public record SpeakerItem(String uri, String itemId, String upnpClass, String descriptor) {

    /**
     * Whether a speaker can be told to queue this provider's items. Global Player's stations are played another way,
     * which comes with step 12.3a.
     *
     * @param provider the music service
     * @return true if it can
     */
    public static boolean plays(MusicItem.Provider provider) {
        return switch (provider) {
            case APPLE_MUSIC -> true;
            case GLOBAL_PLAYER -> false;
        };
    }

    /**
     * How a speaker is told to queue an item: each provider has a table of its own, and a new one does not compile
     * until it has been given here.
     *
     * @param item the item
     * @return what is sent for it
     * @throws IllegalArgumentException if a speaker cannot queue this provider's items
     */
    public static SpeakerItem of(MusicItem item) {
        return switch (item.provider()) {
            case APPLE_MUSIC -> AppleMusic.entry(item);
            case GLOBAL_PLAYER -> throw new IllegalArgumentException("A station is not queued");
        };
    }

    @Override
    public String toString() {
        return "SpeakerItem[upnpClass=" + upnpClass + "]";
    }
}
