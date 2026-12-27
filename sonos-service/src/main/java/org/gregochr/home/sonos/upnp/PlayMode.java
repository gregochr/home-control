package org.gregochr.home.sonos.upnp;

import java.util.Arrays;
import java.util.Optional;

/**
 * Sonos's six play modes, each a shuffle and a repeat, under the names the speaker uses. {@code SHUFFLE} includes
 * repeat all; without repeat it is {@code SHUFFLE_NOREPEAT}. In probe 12.0 the speaker accepted all six names and
 * read each back as set.
 */
enum PlayMode {

    NORMAL(false, Repeat.NONE),
    REPEAT_ALL(false, Repeat.ALL),
    REPEAT_ONE(false, Repeat.ONE),
    SHUFFLE_NOREPEAT(true, Repeat.NONE),
    SHUFFLE(true, Repeat.ALL),
    SHUFFLE_REPEAT_ONE(true, Repeat.ONE);

    private enum Repeat {
        NONE, ALL, ONE
    }

    private final boolean shuffles;
    private final Repeat repeat;

    PlayMode(boolean shuffles, Repeat repeat) {
        this.shuffles = shuffles;
        this.repeat = repeat;
    }

    /** The mode of a name, or empty for one that is not in the table. */
    static Optional<PlayMode> of(String name) {
        return Arrays.stream(values()).filter(mode -> mode.name().equals(name)).findFirst();
    }

    /** The mode with this one's repeat and the given shuffle. */
    PlayMode withShuffle(boolean wanted) {
        return Arrays.stream(values()).filter(mode -> mode.shuffles == wanted && mode.repeat == repeat).findFirst()
            .orElseThrow();
    }
}
