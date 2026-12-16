package org.gregochr.home.sonos.art;

import org.gregochr.home.sonos.device.ArtResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns what a fetch came to ({@link ArtResult}) into the answer the cache keeps, and logs one DEBUG line per fetch:
 * the outcome's kind (a refusal's kind too), the sniffed type, the size, the milliseconds and the source kind (speaker
 * or outside) and whether an outside redirect was followed (ADR-0034), and never a reference, a path, an art id, a
 * host, an address, a {@code Location} or a player.
 */
final class ArtAnswers {

    private static final Logger LOG = LoggerFactory.getLogger(ArtAnswers.class);
    private static final long NANOS_PER_MILLI = 1_000_000L;

    private ArtAnswers() {
    }

    /**
     * Maps a result and logs it.
     *
     * @param result what the fetch came to
     * @param elapsedNanos how long it took
     * @param source where it was fetched from, {@code speaker} or {@code outside}
     * @return the answer
     */
    static ArtAnswer settled(ArtResult result, long elapsedNanos, String source) {
        return settled(result, elapsedNanos, source, false);
    }

    /**
     * Maps a result and logs it, for a fetch that may have followed a redirect.
     *
     * @param result what the fetch came to
     * @param elapsedNanos how long the whole fetch took, every hop together
     * @param source where it was fetched from, {@code speaker} or {@code outside}
     * @param redirected whether an outside redirect was followed
     * @return the answer
     */
    static ArtAnswer settled(ArtResult result, long elapsedNanos, String source, boolean redirected) {
        ArtAnswer answer = switch (result) {
            case ArtResult.Image image -> new ArtAnswer.Image(image);
            case ArtResult.Refused _, ArtResult.NotFound _ -> ArtAnswer.NO_ART;
            case ArtResult.SpeakerError _ -> ArtAnswer.DEVICE_ERROR;
            case ArtResult.TimedOut _ -> ArtAnswer.TIMED_OUT;
            case ArtResult.SourceGone _ -> ArtAnswer.SOURCE_GONE;
            case ArtResult.Interrupted _, ArtResult.Busy _ -> ArtAnswer.BUSY;
        };
        log(result, elapsedNanos, source, redirected);
        return answer;
    }

    private static void log(ArtResult result, long elapsedNanos, String source, boolean redirected) {
        if (!LOG.isDebugEnabled()) {
            return;
        }
        String type = result instanceof ArtResult.Image image ? image.type().name() : "none";
        int size = result instanceof ArtResult.Image image ? image.size() : 0;
        String outcome = result instanceof ArtResult.Refused refused ? "Refused:" + refused.reason().label()
            : result.getClass().getSimpleName();
        LOG.debug("Art fetch ended: outcome={} type={} bytes={} elapsedMs={} source={} redirectFollowed={}",
            outcome, type, size, elapsedNanos / NANOS_PER_MILLI, source, redirected);
    }
}
