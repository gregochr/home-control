package org.gregochr.home.sonos.device;

/** What a coordinator is doing, in the service's words (PLAN 5.1). */
public enum TransportState {

    /** Audio is playing. */
    PLAYING,

    /** Paused. Sonos says {@code PAUSED_PLAYBACK}. */
    PAUSED,

    /** Stopped. */
    STOPPED,

    /** Changing between states, or loading. */
    TRANSITIONING,

    /** Nothing is loaded. Sonos says {@code NO_MEDIA_PRESENT}. */
    NO_MEDIA
}
