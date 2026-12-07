package org.gregochr.home.sonos.device;

/**
 * What a speaker reports about one player: a partial, holding only what the event or the read carried. Several
 * components name a URI or metadata, which is why {@link #toString()} shows none of them.
 *
 * @param transport the transport state, or null
 * @param avTransportUri the AVTransport URI, or null
 * @param source the kind of source that URI means, or null when there was no URI
 * @param currentTrackUri the current track's URI, or null
 * @param track the current track, or null
 * @param enqueuedMetadata the metadata the player was started with, or null
 * @param volume the player's own volume, 0 to 100, or null
 * @param muted whether the player is muted, or null
 * @param fixedVolume whether the player's output volume is fixed, or null
 */
public record PlayerReport(TransportState transport, String avTransportUri, SourceKind source,
                           String currentTrackUri, Track track, String enqueuedMetadata, Integer volume,
                           Boolean muted, Boolean fixedVolume) {

    /**
     * A report with nothing in it, to build on.
     *
     * @return an empty report
     */
    public static PlayerReport empty() {
        return new PlayerReport(null, null, null, null, null, null, null, null, null);
    }

    @Override
    public String toString() {
        return "PlayerReport[transport=" + transport + ", source=" + source + ", volume=" + volume
            + ", muted=" + muted + ", fixedVolume=" + fixedVolume + ", hasTrack=" + (track != null) + "]";
    }
}
