package org.gregochr.home.deck.events;

import java.util.List;

import org.gregochr.home.platform.core.media.MusicItem;

/**
 * A Sonos room, from its {@code reported} state, {@code desired.volume.volume}, {@code desired.grouping.members} and
 * {@code desired.mute.muted}.
 *
 * @param online whether the room's speaker answers, or null if unknown
 * @param gone true only when the service says the player left the household
 * @param playback {@code PLAYING}, {@code PAUSED}, {@code STOPPED}, {@code TRANSITIONING} or {@code NO_MEDIA}
 * @param reportedVolume the room's own reported volume
 * @param fixedVolume whether the room's output is fixed
 * @param reportedMembers the reported group members, or null if unknown
 * @param trackTitle the track's title
 * @param trackArtist the track's artist
 * @param streamTitle the title of a stream started through the service
 * @param favourite the key of the favourite the room is loaded with, or null
 * @param item the music item the room is loaded with, or null when there is none or what was sent is not one
 * @param desiredVolume the volume asked for, if a volume command is pending or settling
 * @param desiredMembers the group members asked for, or null if no grouping command is pending
 * @param reportedMuted whether the room's own speaker is reported muted, or null if unknown
 * @param desiredMuted the mute asked for, if a mute command is pending or settling, else null
 */
public record SonosRoomView(Boolean online, boolean gone, String playback, Integer reportedVolume,
        Boolean fixedVolume, List<String> reportedMembers, String trackTitle, String trackArtist,
        String streamTitle, String favourite, MusicItem item, Integer desiredVolume, List<String> desiredMembers,
        Boolean reportedMuted, Boolean desiredMuted) implements View {

    /** A room about which nothing is known. */
    public static final SonosRoomView UNKNOWN = new SonosRoomView(null, false, null, null, null, null, null, null,
        null, null, null, null, null, null, null);

    /** Copies the member lists, which stay null when unknown. */
    public SonosRoomView {
        reportedMembers = reportedMembers == null ? null : List.copyOf(reportedMembers);
        desiredMembers = desiredMembers == null ? null : List.copyOf(desiredMembers);
    }
}
