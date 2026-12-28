package org.gregochr.home.sonos.relay;

import java.net.InetAddress;
import java.time.Duration;
import java.util.Optional;

import org.gregochr.home.platform.core.time.Deadline;

/**
 * One reader of a station, from about 15 s behind its newest audio. It is used by one thread and must be closed.
 */
public final class Listener implements AutoCloseable {

    /** How far behind the newest audio a new listener starts. */
    static final Duration START_BEHIND = Duration.ofSeconds(15);
    private static final int CHUNK_MOST = 16_384;

    private final Station station;
    private final InetAddress from;
    private long position = -1;
    private boolean ended;
    private boolean left;

    Listener(Station station, InetAddress from) {
        this.station = station;
        this.from = from;
    }

    /**
     * Reads the next audio, always whole bytes of one title.
     *
     * @param deadline when to give up
     * @return the audio, or empty if none came in time or the station ended
     * @throws InterruptedException if the thread is interrupted
     */
    public Optional<Chunk> next(Deadline deadline) throws InterruptedException {
        return station.next(this, deadline);
    }

    /** The audio last read has been written out to the listener. */
    void took() {
        station.took(from);
    }

    /** Whether the station has stopped, so that nothing more will come. */
    public boolean ended() {
        return ended;
    }

    /** Leaves the station, saying how the connection ended. Only the first call counts. */
    public void close(EndReason reason) {
        if (!left) {
            left = true;
            station.leave(from, reason);
        }
    }

    @Override
    public void close() {
        close(EndReason.CLIENT_CLOSED);
    }

    /** The next audio held for this listener, if any; call with the station's lock held. */
    Chunk read(AudioRing ring) {
        if (position < 0) {
            if (ring.ready() <= ring.base()) {
                return null;
            }
            position = ring.startPosition(START_BEHIND);
        }
        Chunk chunk = ring.read(position, CHUNK_MOST);
        if (chunk != null) {
            // A listener that fell out of the ring carries on from its oldest audio.
            position = Math.max(position, ring.base()) + chunk.audio().length;
        }
        return chunk;
    }

    void stationEnded() {
        ended = true;
    }
}
