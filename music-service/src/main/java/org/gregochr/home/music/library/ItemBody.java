package org.gregochr.home.music.library;

import org.gregochr.home.platform.core.media.MusicItem;

/**
 * An item as the API writes it, which a client copies as it is into a play.
 *
 * @param provider the music service
 * @param type the kind of thing
 * @param id the provider's id
 */
public record ItemBody(String provider, String type, String id) {

    /**
     * An item as the API writes it.
     *
     * @param item the item
     * @return the body
     */
    public static ItemBody of(MusicItem item) {
        return new ItemBody(item.provider().label(), item.type().label(), item.id());
    }

    @Override
    public String toString() {
        return "ItemBody[" + provider + ":" + type + "]";
    }
}
