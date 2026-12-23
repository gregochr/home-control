package org.gregochr.home.sonos.relay;

/** How a listener's connection ended. */
public enum EndReason {
    /** The listener closed or reset the connection. */
    CLIENT_CLOSED,
    /** A write to the listener made no progress for too long. */
    WRITE_STUCK,
    /** The station stopped: it was closed or judged unsuitable. */
    STATION_ENDED,
    /** No audio ever became available to send. */
    NO_AUDIO,
    /** The relay is shutting down. */
    SHUTDOWN
}
