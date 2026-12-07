package org.gregochr.home.sonos.device;

/** Where a room's audio comes from, read from its AVTransport URI (STEP-4, "Source kind"). */
public enum SourceKind {

    /** The room's own queue. */
    QUEUE,

    /** A radio station or an HLS stream the speaker treats as radio. */
    RADIO,

    /** A television, through a soundbar. */
    TV,

    /** A line-in. */
    LINEIN,

    /** AirPlay. */
    AIRPLAY,

    /** Spotify Connect and the like. */
    CONNECT,

    /** The room is a member of a group, so its source is its coordinator's. */
    MEMBER,

    /** A plain http or https stream. */
    STREAM,

    /** No URI at all. */
    NONE,

    /** Anything else. */
    OTHER
}
