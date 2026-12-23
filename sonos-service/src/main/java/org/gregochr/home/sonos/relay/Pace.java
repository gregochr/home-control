package org.gregochr.home.sonos.relay;

import java.time.Duration;
import java.util.Optional;

/**
 * Judges from one connection whether its audio comes like a broadcast: after the opening burst at about the speed it
 * plays. A file sent without a length comes far faster, and bytes that hold no frames are no audio at all.
 */
final class Pace {

    /** How much playing time may come ahead of real time: a station replays about 15 s. */
    static final Duration BURST_MOST = Duration.ofSeconds(40);
    /** How long the opening burst may take, and how long the pace is then measured. */
    static final Duration BURST_TIME = Duration.ofSeconds(3);
    static final Duration MEASURED = Duration.ofSeconds(8);
    /** The bytes without a frame after which there is no audio here. */
    static final int FRAMELESS_MOST = 65_536;
    private static final double SLOWEST = 0.5;
    private static final double FASTEST = 2.0;

    private final long heldBefore;
    private final long began;
    private long bytes;
    private long markedAt;
    private long markedAudio;
    private boolean marked;

    Pace(long heldBefore, long began) {
        this.heldBefore = heldBefore;
        this.began = began;
    }

    /** Looks at what has come by now; empty while it cannot say. */
    Optional<Verdict> judge(long held, long now, int count) {
        bytes += count;
        long audio = held - heldBefore;
        long elapsed = now - began;
        if (audio - elapsed > BURST_MOST.toNanos() || audio == 0 && bytes > FRAMELESS_MOST) {
            return Optional.of(Verdict.UNSUITABLE);
        }
        if (!marked) {
            if (audio > 0 && elapsed >= BURST_TIME.toNanos()) {
                marked = true;
                markedAt = now;
                markedAudio = audio;
            }
            return Optional.empty();
        }
        long measured = now - markedAt;
        if (measured < MEASURED.toNanos()) {
            return Optional.empty();
        }
        double speed = (double) (audio - markedAudio) / measured;
        return Optional.of(speed >= SLOWEST && speed <= FASTEST ? Verdict.SUITABLE : Verdict.UNSUITABLE);
    }
}
