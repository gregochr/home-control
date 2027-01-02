package org.gregochr.home.sonos.room;

import java.util.Optional;

import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.EventService;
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
 * @param trackSaid whether a report has said what the track is, or that there is none
 * @param metadataSaid whether a report has carried the metadata of what is loaded
 */
record PlayerParts(TransportState transport, String avTransportUri, SourceKind source, Track track, Integer volume,
                   Boolean muted, Boolean fixedVolume, ArtRef trackArt, ArtRef avTransportArt, String enqueuedUri,
                   boolean trackSaid, boolean metadataSaid, Heard heard) {

    /**
     * What has been missed since it was last heard whole (ADR-0045). The values above are kept either way.
     *
     * @param avLost changes to the transport may have been missed
     * @param rcLost changes to the volume, mute or fixed output may have been missed
     * @param originLost what the queue was filled from may have changed unheard: only an event says it
     * @param loadedOnce whether what this player is loaded with has ever been said, a queue's source or no; that it
     *     follows another says nothing of it
     */
    record Heard(boolean avLost, boolean rcLost, boolean originLost, boolean loadedOnce) {

        static final Heard ALL = new Heard(false, false, false, false);
    }

    private static final String QUEUE_PREFIX = "x-rincon-queue:";

    private static final String MEMBER_PREFIX = "x-rincon:";

    static final PlayerParts EMPTY = new PlayerParts(null, null, null, null, null, null, null, null, null, null,
        false, false, Heard.ALL);

    PlayerParts merge(PlayerReport report) {
        PlayerParts merged = new PlayerParts(
            newest(report.transport(), transport),
            newest(report.avTransportUri(), avTransportUri),
            newest(report.source(), source),
            mergedTrack(report),
            newest(report.volume(), volume),
            newest(report.muted(), muted),
            newest(report.fixedVolume(), fixedVolume),
            mergedTrackArt(report),
            mergedAvTransportArt(report),
            newest(report.enqueuedUri(), enqueuedUri),
            trackSaid || !(report.track() instanceof TrackState.Absent),
            metadataSaid || report.avTransportMetadata() != null,
            heard);
        return merged.with(new Heard(heard.avLost(), heard.rcLost(),
            heard.originLost() && report.enqueuedUri() == null,
            heard.loadedOnce() || merged.saysWhatIsLoaded()));
    }

    private static <T> T newest(T reported, T before) {
        return reported != null ? reported : before;
    }

    /** The same after a change on this service may have been missed. */
    PlayerParts lost(EventService service) {
        boolean av = service == EventService.AV_TRANSPORT;
        return with(new Heard(heard.avLost() || av, heard.rcLost() || service == EventService.RENDERING_CONTROL,
            heard.originLost() || av, heard.loadedOnce()));
    }

    /** The same when the player cannot be heard at all. */
    PlayerParts unheard() {
        return lost(EventService.AV_TRANSPORT).lost(EventService.RENDERING_CONTROL);
    }

    /** The same with what a queue was filled from lost or not, as given. */
    PlayerParts originLost(boolean originLost) {
        return with(new Heard(heard.avLost(), heard.rcLost(), originLost, heard.loadedOnce()));
    }

    /** The same once this service has been heard whole again. */
    PlayerParts heardWhole(EventService service) {
        return with(new Heard(heard.avLost() && service != EventService.AV_TRANSPORT,
            heard.rcLost() && service != EventService.RENDERING_CONTROL, heard.originLost(), heard.loadedOnce()));
    }

    private PlayerParts with(Heard now) {
        return new PlayerParts(transport, avTransportUri, source, track, volume, muted, fixedVolume, trackArt,
            avTransportArt, enqueuedUri, trackSaid, metadataSaid, now);
    }

    /** Whether it is heard what the player plays from: what a queue was filled from only an event says. */
    boolean mediaHeard() {
        return !heard.avLost() && mediaSaid()
            && !(heard.originLost() && avTransportUri.startsWith(QUEUE_PREFIX));
    }

    /** Whether the address names what is loaded, nothing included: a member's names only whom it follows. */
    private boolean saysWhatIsLoaded() {
        return avTransportUri != null && !avTransportUri.startsWith(MEMBER_PREFIX);
    }

    /** Whether it is known what the player plays from, nothing included. */
    boolean mediaSaid() {
        return avTransportUri != null && (!avTransportUri.startsWith(QUEUE_PREFIX) || enqueuedUri != null);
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

    /**
     * The media key of what the player was already loaded with, when this is the first word of what it is loaded with
     * and names the media: whether this service had started it cannot be told. A queue whose source is said only
     * later was seen first, so nothing loaded after it was there before.
     *
     * @param before the parts as they were
     * @return the key, or empty if this is not the first word or it names no media
     */
    Optional<String> foundSince(PlayerParts before) {
        return before.heard().loadedOnce() || !saysWhatIsLoaded() || !mediaSaid() ? Optional.empty()
            : Optional.ofNullable(MediaUris.key(mediaUri()));
    }
}
