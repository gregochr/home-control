package org.gregochr.home.sonos.device;

import java.util.Objects;

/**
 * What a report says about the current track. A partial report must tell "this event did not carry the track" from
 * "the track was cleared", so there are three states: {@link Absent} (the variable was not in the event or the
 * read, or its value was unreadable: keep what you had), {@link Cleared} (the speaker said there is no track, such
 * as an empty or not-implemented value or a document naming nothing: forget the track) and {@link Present}.
 */
public sealed interface TrackState permits TrackState.Absent, TrackState.Cleared, TrackState.Present {

    /** The only {@link Absent}. */
    TrackState ABSENT = new Absent();

    /** The only {@link Cleared}. */
    TrackState CLEARED = new Cleared();

    /** The report did not carry the track. */
    record Absent() implements TrackState {
    }

    /** The speaker said there is no track. */
    record Cleared() implements TrackState {
    }

    /**
     * The speaker named a track.
     *
     * @param track the track
     * @param art where the track's art is, or null if its metadata named none
     */
    record Present(Track track, ArtRef art) implements TrackState {

        /**
         * A track with no art.
         *
         * @param track the track
         */
        public Present(Track track) {
            this(track, null);
        }

        /**
         * Checks the track.
         *
         * @throws NullPointerException if the track is null
         */
        public Present {
            Objects.requireNonNull(track, "track");
        }
    }
}
