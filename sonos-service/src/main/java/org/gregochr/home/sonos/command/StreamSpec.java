package org.gregochr.home.sonos.command;

import java.util.List;

import org.gregochr.home.sonos.device.StreamTarget;

/**
 * Plays a stream URL. The device URI inside the target is built from the validated URL and can carry a token, so it
 * is never shown ({@link StreamTarget#toString()} omits it).
 *
 * @param stream the stream to play
 * @param members the rooms to group with, or null to keep the current grouping
 * @param volume the volume to set first, or null
 */
public record StreamSpec(StreamTarget stream, List<String> members, Integer volume) implements PlaySpec {

    /**
     * Copies the members.
     */
    public StreamSpec {
        members = members == null ? null : List.copyOf(members);
    }

    @Override
    public String name() {
        return "stream";
    }
}
