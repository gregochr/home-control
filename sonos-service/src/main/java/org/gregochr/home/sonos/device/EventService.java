package org.gregochr.home.sonos.device;

/** A service a player publishes events for: the ones the service follows. */
public enum EventService {
    /** Transport state, the loaded URI and the current track. */
    AV_TRANSPORT,
    /** Volume, mute and fixed output. */
    RENDERING_CONTROL,
    /** The household's zone groups. */
    ZONE_GROUP_TOPOLOGY,
    /** The favourites and the other containers. */
    CONTENT_DIRECTORY
}
