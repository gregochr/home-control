package org.gregochr.home.sonos.device;

/** A favourite's {@code r:type}. */
public enum FavouriteType {

    /** A favourite that can be played (the speaker's default when it says nothing). */
    INSTANT_PLAY,

    /** A link into a music service's browse tree: listed, but never playable. */
    SHORTCUT
}
