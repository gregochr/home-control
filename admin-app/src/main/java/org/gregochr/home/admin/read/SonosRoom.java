package org.gregochr.home.admin.read;

import java.util.List;

/**
 * One Sonos room as {@code GET /v1/state} reports it. Every field the service left out or sent as another type is
 * null (unknown), for this room only; {@code gone} is true only for a JSON {@code true}.
 *
 * @param key the room's key
 * @param online whether commands to the room can work
 * @param gone whether the speaker has left the household
 * @param apiDisabled whether the speaker refuses the service
 * @param coordinator the key of the group's coordinator
 * @param members every room of the group, including this one; empty for a sleeping room, null if the service
 *     did not send a list
 * @param playback {@code PLAYING}, {@code PAUSED}, {@code STOPPED}, {@code TRANSITIONING} or {@code NO_MEDIA}
 * @param volume the room's own volume, 0 to 100
 * @param muted whether the room is muted
 * @param fixedVolume whether the room's output is fixed
 * @param title the track's title
 * @param artist the track's artist
 * @param source what the coordinator plays from, such as {@code radio}
 * @param favourite the key of the favourite playing
 * @param streamTitle the title of a stream started through the service
 * @param desiredVolume the volume a command is about to make it, or null
 * @param desiredPresent whether any command's intent is held in {@code desired}
 * @param pendingCommandId the newest queued or running command, or null
 * @param art the art id of what the group plays, 16 lower-case hex characters, or null when there is none or the
 *     service sent another form
 */
public record SonosRoom(String key, Boolean online, boolean gone, Boolean apiDisabled, String coordinator,
        List<String> members, String playback, Integer volume, Boolean muted, Boolean fixedVolume, String title,
        String artist, String source, String favourite, String streamTitle, Integer desiredVolume,
        boolean desiredPresent, String pendingCommandId, String art) {
}
