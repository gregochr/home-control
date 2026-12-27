package org.gregochr.home.sonos.room;

import org.gregochr.home.platform.core.media.MusicItem;

/**
 * The music item a room is loaded with, in its reported state (docs/STEP-12.md section 4). {@link #toString()} does
 * not show the id, as that of a shared playlist points to a person's.
 *
 * @param provider the music service's API name
 * @param type the type's API name
 * @param id the service's id
 */
public record ItemValue(String provider, String type, String id) {

    static ItemValue of(MusicItem item) {
        return new ItemValue(item.provider().label(), item.type().label(), item.id());
    }

    @Override
    public String toString() {
        return "ItemValue[" + provider + ":" + type + "]";
    }
}
