package org.gregochr.home.sonos.device;

import java.util.Locale;

/** The step of a command at which a device call failed, named for problems and logs. */
public enum Step {

    /** {@code GetZoneGroupState}. */
    READ_TOPOLOGY,

    /** {@code GetTransportInfo}. */
    TRANSPORT_INFO,

    /** {@code GetMediaInfo}. */
    MEDIA_INFO,

    /** {@code GetPositionInfo}. */
    POSITION_INFO,

    /** {@code Play}. */
    PLAY,

    /** {@code Pause}. */
    PAUSE,

    /** {@code Next}. */
    NEXT,

    /** {@code Previous}. */
    PREVIOUS,

    /** {@code GetVolume}. */
    GET_VOLUME,

    /** {@code SetVolume}. */
    SET_VOLUME,

    /** {@code GetMute}. */
    GET_MUTE,

    /** {@code SetMute}. */
    SET_MUTE,

    /** {@code GetOutputFixed}. */
    GET_OUTPUT_FIXED,

    /** {@code Browse} of the favourites. */
    BROWSE,

    /** {@code SetAVTransportURI} that joins a group ({@code x-rincon:}). */
    JOIN,

    /** {@code BecomeCoordinatorOfStandaloneGroup}. */
    LEAVE,

    /** {@code SetAVTransportURI} that loads something to play. */
    SET_URI,

    /** {@code AddURIToQueue}. */
    ADD_TO_QUEUE,

    /** {@code Seek} to a track of the queue. */
    SEEK,

    /** {@code RemoveTrackRangeFromQueue}. */
    REMOVE_TRACKS,

    /** {@code GetTransportSettings}: the play mode. */
    TRANSPORT_SETTINGS,

    /** {@code SetPlayMode}. */
    SET_PLAY_MODE,

    /** {@code GetHouseholdID}. */
    HOUSEHOLD_ID,

    /** The device description GET. */
    DEVICE_DESCRIPTION;

    /**
     * The step's name as problems and logs show it, in lower case with hyphens.
     *
     * @return for example {@code set-volume}
     */
    public String label() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
