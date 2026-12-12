package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * One Sonos room's card.
 *
 * @param roomName the room's display name
 * @param roomLetter the tile's letter
 * @param roomPath the room's API path, {@code /v1/rooms/<key>}
 * @param roomPillText the status in words
 * @param roomPillTone the CSS class suffix of the status colour
 * @param roomPlaying whether it is playing, which shows the indicator
 * @param roomHasTrack whether there is a track line
 * @param roomTrack the track line, {@code artist - title} or the stream's title
 * @param roomHasSource whether the source is known
 * @param roomSource the source, such as {@code radio}
 * @param roomHasFavourite whether a favourite is playing
 * @param roomFavourite the favourite's name
 * @param roomHasVolume whether the volume is known
 * @param roomVolume the volume for the meter, 0 to 100
 * @param roomVolumeText the volume in words, such as {@code 18 % -> 22 %, muted}
 * @param roomHasGroup whether the group line shows
 * @param roomGroup the group line, such as {@code leads bed1}
 * @param roomHasActivity whether a command is pending or settling
 * @param roomActivity {@code pending} or {@code settling}
 * @param roomHasArt whether the room has art, which shows over the tile
 * @param roomArt the art's address on the relay, without its leading slash; empty when there is none
 */
public record RoomCard(String roomName, String roomLetter, String roomPath, String roomPillText,
        String roomPillTone, boolean roomPlaying, boolean roomHasTrack, String roomTrack, boolean roomHasSource,
        String roomSource, boolean roomHasFavourite, String roomFavourite, boolean roomHasVolume, int roomVolume,
        String roomVolumeText, boolean roomHasGroup, String roomGroup, boolean roomHasActivity,
        String roomActivity, boolean roomHasArt, String roomArt) {

    /**
     * Checks the text parts.
     *
     * @throws NullPointerException if a text is null
     */
    public RoomCard {
        Objects.requireNonNull(roomName, "roomName");
        Objects.requireNonNull(roomLetter, "roomLetter");
        Objects.requireNonNull(roomPath, "roomPath");
        Objects.requireNonNull(roomPillText, "roomPillText");
        Objects.requireNonNull(roomPillTone, "roomPillTone");
        Objects.requireNonNull(roomTrack, "roomTrack");
        Objects.requireNonNull(roomSource, "roomSource");
        Objects.requireNonNull(roomFavourite, "roomFavourite");
        Objects.requireNonNull(roomVolumeText, "roomVolumeText");
        Objects.requireNonNull(roomGroup, "roomGroup");
        Objects.requireNonNull(roomActivity, "roomActivity");
        Objects.requireNonNull(roomArt, "roomArt");
    }
}
