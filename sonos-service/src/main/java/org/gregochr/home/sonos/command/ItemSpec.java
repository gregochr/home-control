package org.gregochr.home.sonos.command;

import java.util.List;

import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.sonos.device.SpeakerItem;
import org.gregochr.home.sonos.device.ItemTarget;

/**
 * Plays a music service's item, replacing the queue of the room's group (docs/STEP-12.md section 3).
 *
 * @param target the item and its title; its {@code toString} shows neither the id nor the title
 * @param members the rooms to group with, or null to keep the current grouping
 * @param volume the volume to set first, or null
 */
public record ItemSpec(ItemTarget target, List<String> members, Integer volume) implements PlaySpec {

    /**
     * Copies the members.
     */
    public ItemSpec {
        members = members == null ? null : List.copyOf(members);
    }

    /** A station is relayed, and is known there by its number. */
    @Override
    public String relayId() {
        return isStation() ? target.item().id() : null;
    }

    /** Whether the item is a station, which is loaded and played rather than queued. */
    boolean isStation() {
        return target.item().type() == MusicItem.Type.STATION;
    }

    /** The address the speaker is given for the item. */
    String uri() {
        return SpeakerItem.of(target.item()).uri();
    }

    @Override
    public String name() {
        return "item";
    }
}
