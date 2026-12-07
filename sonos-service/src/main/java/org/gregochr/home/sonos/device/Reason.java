package org.gregochr.home.sonos.device;

/** Why a speaker could not be reached. */
public enum Reason {

    /** The speaker refused the connection. */
    CONNECT_REFUSED,

    /** No route to the speaker, or the connection could not be made in time. */
    NO_ROUTE,

    /** The connection was reset. */
    RESET
}
