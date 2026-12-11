package org.gregochr.home.sonos.room;

import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;

/**
 * What has been reported about one player so far: events and reads each carry part of it, so each report is merged
 * over the last. The transport, track and source of a group are those of its coordinator; the volume, mute and fixed
 * output are the player's own.
 *
 * @param transport the transport state
 * @param avTransportUri what the player is loaded with; never shown
 * @param source the kind of that source
 * @param track the track, or null if none is known
 * @param volume the player's volume
 * @param muted whether the player is muted
 * @param fixedVolume whether the player's output is fixed
 * @param enqueuedUri what the queue was filled from, as the last event said (blank when an event cleared it);
 *     never shown
 */
record PlayerParts(TransportState transport, String avTransportUri, SourceKind source, Track track, Integer volume,
                   Boolean muted, Boolean fixedVolume, String enqueuedUri) {

    private static final String QUEUE_PREFIX = "x-rincon-queue:";

    static final PlayerParts EMPTY = new PlayerParts(null, null, null, null, null, null, null, null);

    PlayerParts merge(PlayerReport report) {
        return new PlayerParts(
            report.transport() != null ? report.transport() : transport,
            report.avTransportUri() != null ? report.avTransportUri() : avTransportUri,
            report.source() != null ? report.source() : source,
            switch (report.track()) {
                case TrackState.Absent _ -> track;
                case TrackState.Cleared _ -> null;
                case TrackState.Present present -> present.track();
            },
            report.volume() != null ? report.volume() : volume,
            report.muted() != null ? report.muted() : muted,
            report.fixedVolume() != null ? report.fixedVolume() : fixedVolume,
            report.enqueuedUri() != null ? report.enqueuedUri() : enqueuedUri);
    }

    /**
     * What the room is playing from: the queue's source when the player is loaded with its own queue, else the
     * loaded URI. Null when it is not known.
     *
     * @return the media URI, or null
     */
    String mediaUri() {
        if (avTransportUri != null && avTransportUri.startsWith(QUEUE_PREFIX)) {
            return enqueuedUri == null || enqueuedUri.isBlank() ? null : enqueuedUri;
        }
        return avTransportUri;
    }
}
