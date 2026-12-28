package org.gregochr.home.sonos.room;

import org.gregochr.home.sonos.device.ArtRef;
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
 * @param trackArt where the current track's art is, or null; never shown
 * @param avTransportArt where the art of what the player is loaded with is (a radio station's), or null; never shown
 * @param enqueuedUri what the queue was filled from, as the last event said (blank when an event cleared it);
 *     never shown
 * @param heard what has been said at all, which a null member above cannot tell
 */
record PlayerParts(TransportState transport, String avTransportUri, SourceKind source, Track track, Integer volume,
                   Boolean muted, Boolean fixedVolume, ArtRef trackArt, ArtRef avTransportArt, String enqueuedUri,
                   Heard heard) {

    /**
     * What this run has heard of a player beyond the values themselves.
     *
     * @param track whether a report has said what the track is, or that there is none
     * @param metadata whether a report has carried the metadata of what is loaded
     * @param firstMedia the first media the player was known to play from, or null: what was there before this run
     * @param moved whether it has played from anything else since, or was first known to play from nothing
     */
    record Heard(boolean track, boolean metadata, String firstMedia, boolean moved) {

        static final Heard NOTHING = new Heard(false, false, null, false);
    }

    private static final String QUEUE_PREFIX = "x-rincon-queue:";

    static final PlayerParts EMPTY = new PlayerParts(null, null, null, null, null, null, null, null, null, null,
        Heard.NOTHING);

    PlayerParts merge(PlayerReport report) {
        PlayerParts next = new PlayerParts(
            report.transport() != null ? report.transport() : transport,
            report.avTransportUri() != null ? report.avTransportUri() : avTransportUri,
            report.source() != null ? report.source() : source,
            mergedTrack(report),
            report.volume() != null ? report.volume() : volume,
            report.muted() != null ? report.muted() : muted,
            report.fixedVolume() != null ? report.fixedVolume() : fixedVolume,
            mergedTrackArt(report),
            mergedAvTransportArt(report),
            report.enqueuedUri() != null ? report.enqueuedUri() : enqueuedUri,
            heard);
        return next.hearing(report);
    }

    private PlayerParts hearing(PlayerReport report) {
        boolean trackSaid = heard.track() || !(report.track() instanceof TrackState.Absent);
        boolean metadata = heard.metadata() || report.avTransportMetadata() != null;
        String first = heard.firstMedia();
        boolean moved = heard.moved();
        if (mediaSaid()) {
            String media = mediaUri();
            if (first == null) {
                first = media;
                moved |= media == null || media.isEmpty();
            } else {
                moved |= !first.equals(media);
            }
        }
        return new PlayerParts(transport, avTransportUri, source, track, volume, muted, fixedVolume, trackArt,
            avTransportArt, enqueuedUri, new Heard(trackSaid, metadata, first, moved));
    }

    /** Whether it is known what the player plays from, nothing included. */
    boolean mediaSaid() {
        return avTransportUri != null && (!avTransportUri.startsWith(QUEUE_PREFIX) || enqueuedUri != null);
    }

    /** Whether what it plays from was already there when this run first knew, and has not changed since. */
    boolean sinceBeforeThisRun() {
        return !heard.moved() && heard.firstMedia() != null && heard.firstMedia().equals(mediaUri());
    }

    private Track mergedTrack(PlayerReport report) {
        return switch (report.track()) {
            case TrackState.Absent _ -> track;
            case TrackState.Cleared _ -> null;
            case TrackState.Present present -> present.track();
        };
    }

    private ArtRef mergedTrackArt(PlayerReport report) {
        return switch (report.track()) {
            case TrackState.Absent _ -> trackArt;
            case TrackState.Cleared _ -> null;
            case TrackState.Present present -> present.art();
        };
    }

    /**
     * The art of what is loaded goes with the metadata that names it: a report that carries the metadata replaces it
     * (an empty document, which is the speaker saying it cleared it, clears the art), and a report of a different URI
     * that carries none leaves the old art behind, so a station's logo never outlives the station.
     */
    private ArtRef mergedAvTransportArt(PlayerReport report) {
        if (report.avTransportMetadata() != null) {
            return report.avTransportArt();
        }
        String uri = report.avTransportUri();
        return uri != null && !uri.equals(avTransportUri) ? null : avTransportArt;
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
