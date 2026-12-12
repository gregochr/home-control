package org.gregochr.home.sonos.device;

import java.util.Objects;

/**
 * What a speaker reports about one player: a partial, holding only what the event or the read carried. Several
 * components name a URI or metadata, which is why {@link #toString()} shows none of them.
 *
 * @param transport the transport state, or null
 * @param avTransportUri the AVTransport URI, or null
 * @param source the kind of source that URI means, or null when there was no URI
 * @param avTransportMetadata the DIDL-Lite document that goes with the AVTransport URI (an event's
 *     {@code AVTransportURIMetaData}, a read's {@code CurrentURIMetaData}). Three states: null when the report does
 *     not say (an event that leaves the variable out), empty when it says there is none (the speaker cleared it, or
 *     a full read found it blank), else the document
 * @param enqueuedMetadata the {@code EnqueuedTransportURIMetaData} of an event; a full read does not carry it, so
 *     it is always null on that path
 * @param currentTrackUri the current track's URI, or null
 * @param track the current track: absent, cleared or present (never null)
 * @param volume the player's own volume, 0 to 100, or null
 * @param muted whether the player is muted, or null
 * @param fixedVolume whether the player's output volume is fixed, or null
 * @param avTransportArt the art the AVTransport metadata names (a radio station's logo), or null; it goes with
 *     {@code avTransportMetadata}: a report that carries that metadata carries its art, or none
 * @param enqueuedUri the {@code EnqueuedTransportURI} of an event: what the queue was filled from. Null when the
 *     event does not carry the variable (a full read never does), and so the last value is kept; empty when the
 *     event says it is empty, which clears it
 */
public record PlayerReport(TransportState transport, String avTransportUri, SourceKind source,
                           String avTransportMetadata, String enqueuedMetadata, String currentTrackUri,
                           TrackState track, Integer volume, Boolean muted, Boolean fixedVolume,
                           ArtRef avTransportArt, String enqueuedUri) {

    /**
     * A report that names no AVTransport art and no enqueued URI.
     *
     * @param transport the transport state, or null
     * @param avTransportUri the AVTransport URI, or null
     * @param source the kind of source, or null
     * @param avTransportMetadata the AVTransport metadata, or null
     * @param enqueuedMetadata the enqueued metadata, or null
     * @param currentTrackUri the current track's URI, or null
     * @param track the track state
     * @param volume the volume, or null
     * @param muted whether muted, or null
     * @param fixedVolume whether the volume is fixed, or null
     */
    public PlayerReport(TransportState transport, String avTransportUri, SourceKind source,
                        String avTransportMetadata, String enqueuedMetadata, String currentTrackUri,
                        TrackState track, Integer volume, Boolean muted, Boolean fixedVolume) {
        this(transport, avTransportUri, source, avTransportMetadata, enqueuedMetadata, currentTrackUri, track,
            volume, muted, fixedVolume, null, null);
    }

    /**
     * Checks the track state.
     *
     * @throws NullPointerException if the track state is null
     */
    public PlayerReport {
        Objects.requireNonNull(track, "track");
    }

    /**
     * A report with nothing in it, to build on.
     *
     * @return an empty report
     */
    public static PlayerReport empty() {
        return new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, null, null, null, null, null);
    }

    @Override
    public String toString() {
        return "PlayerReport[transport=" + transport + ", source=" + source + ", volume=" + volume
            + ", muted=" + muted + ", fixedVolume=" + fixedVolume + ", track=" + track.getClass().getSimpleName() + "]";
    }
}
