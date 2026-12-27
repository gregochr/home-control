package org.gregochr.home.sonos.upnp.link;

import org.gregochr.home.sonos.device.PlayerId;

/** Who {@link PlayerHealth} tells about checks. Each call only enqueues: it never blocks and never throws. */
interface HealthWatcher {

    /** Wired to nothing: every call is ignored. */
    HealthWatcher NONE = new HealthWatcher() {
        @Override
        public void ask(PlayerId player) {
            // No checks are wired up: nothing to do.
        }

        @Override
        public void askAtOnce(PlayerId player) {
            // No checks are wired up: nothing to do.
        }

        @Override
        public void turned(PlayerId player) {
            // No checks are wired up: nothing to do.
        }

        @Override
        public void forgotten(PlayerId player) {
            // No checks are wired up: nothing to do.
        }
    };

    /**
     * A check is wanted: a call timed out, or a silent check needs a second.
     *
     * @param player the player
     */
    void ask(PlayerId player);

    /**
     * A check is wanted at once: the player showed a sign of life while it is in doubt.
     *
     * @param player the player
     */
    void askAtOnce(PlayerId player);

    /**
     * The player went offline or came back.
     *
     * @param player the player
     */
    void turned(PlayerId player);

    /**
     * The topology no longer names the player.
     *
     * @param player the player
     */
    void forgotten(PlayerId player);
}
