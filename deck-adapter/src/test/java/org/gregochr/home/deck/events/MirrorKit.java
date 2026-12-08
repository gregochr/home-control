package org.gregochr.home.deck.events;

import java.util.Map;

/** Lets tests outside the events package fill a mirror directly, as a snapshot would. */
public final class MirrorKit {

    private MirrorKit() {
    }

    /** Replaces the mirror's views and epoch. */
    public static void snapshot(Mirror mirror, String epoch, Map<String, View> views) {
        mirror.locked(() -> mirror.replace(epoch, views));
    }
}
