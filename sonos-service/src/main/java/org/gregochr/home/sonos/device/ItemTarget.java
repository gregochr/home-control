package org.gregochr.home.sonos.device;

import java.time.Duration;
import java.util.Objects;

import org.gregochr.home.platform.core.media.MusicItem;

/**
 * An item to play, as the device sees it.
 *
 * @param item the item
 * @param title the title the speaker is given, possibly empty; {@link #toString()} does not show it
 * @param shuffle what the caller asked of shuffle
 */
public record ItemTarget(MusicItem item, String title, Shuffle shuffle) {

    /**
     * The longest the adding of an item to the queue may take, as a container of several hundred songs takes longer
     * than other calls. Probe 12.0 saw 0.5 to 1.0 s for 1, 40 and 74 tracks; longer playlists are untested, so the
     * limit is left generous (docs/STEP-12.md sections 2 and 3).
     */
    public static final Duration ADD_LIMIT = Duration.ofSeconds(15);

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public ItemTarget {
        Objects.requireNonNull(item, "item");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(shuffle, "shuffle");
    }

    /**
     * An item whose play says nothing about shuffle.
     *
     * @param item the item
     * @param title the title, possibly empty
     */
    public ItemTarget(MusicItem item, String title) {
        this(item, title, Shuffle.LEFT_ALONE);
    }

    @Override
    public String toString() {
        return "ItemTarget[" + item + "]";
    }
}
