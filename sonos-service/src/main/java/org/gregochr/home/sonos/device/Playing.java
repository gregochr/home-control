package org.gregochr.home.sonos.device;

/**
 * What one direct read found a coordinator doing. The two URIs are read together, so a track URI is never paired with
 * another source's media URI; when the media URI changed during the read, both are null. They can hold a token, so
 * neither is shown.
 *
 * @param transport the transport state
 * @param mediaUri what the player is loaded with, or null
 * @param trackUri the current track's URI, or null
 */
public record Playing(TransportState transport, String mediaUri, String trackUri) {

    @Override
    public String toString() {
        return "Playing[transport=" + transport + "]";
    }
}
