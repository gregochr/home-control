package org.gregochr.home.sonos.device;

import java.util.Optional;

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
     * Whether a speaker can play this provider's items: Apple Music's are queued, and Global Player's stations are
     * loaded and played.
     *
     * @param provider the music service
     * @return true if it can
     */
    public static boolean plays(MusicItem.Provider provider) {
        return switch (provider) {
            case APPLE_MUSIC -> true;
            case GLOBAL_PLAYER -> true;
        };
    }

    /**
     * How a speaker is told what an item is: each provider has a table of its own, and a new one does not compile
     * until it has been given here.
     *
     * @param item the item
     * @return what is sent for it
     */
    public static SpeakerItem of(MusicItem item) {
        return switch (item.provider()) {
            case APPLE_MUSIC -> AppleMusic.entry(item);
            case GLOBAL_PLAYER -> GlobalPlayer.entry(item.id());
        };
    }

    /**
     * The item an address names, whichever app loaded it (docs/STEP-12.md section 4).
     *
     * @param uri the address a speaker reports, or null
     * @return the item, or empty if no provider's table has the address
     */
    public static Optional<MusicItem> read(String uri) {
        return Optional.ofNullable(uri)
            .flatMap(address -> AppleMusic.read(address).or(() -> GlobalPlayer.read(address)));
    }

    @Override
    public String toString() {
        return "SpeakerItem[upnpClass=" + upnpClass + "]";
    }
}
