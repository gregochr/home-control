package org.gregochr.home.sonos.relay;

import java.net.InetAddress;
import java.util.HashSet;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A station's open cut, if it has one. Not thread safe, {@link #send} aside: the station's lock guards it.
 */
final class CutTracker {

    private final Stations stations;
    private final Set<InetAddress> speakers = new HashSet<>();
    /** The cut that has ended and is still to be sent. */
    private final AtomicReference<Cut> ended = new AtomicReference<>();
    private Object station;
    private long number;
    private boolean open;
    private boolean joined;
    private long startedAt;

    /** A station's cuts go by its number until {@link #identified} says what it is. */
    CutTracker(long station, Stations stations) {
        this.station = station;
        this.stations = stations;
    }

    void identified(Object identity) {
        station = identity;
    }

    /** Opens a cut that began with the last audio; one that is open already goes on. */
    void begin(long lastAudio, Set<InetAddress> listening) {
        if (!open) {
            open = true;
            joined = true;
            number = stations.nextCut();
            startedAt = lastAudio;
            speakers.clear();
            speakers.addAll(listening);
        }
    }

    void listener(InetAddress from) {
        if (open) {
            speakers.add(from);
        }
    }

    /** A new connection: what an earlier one failed to match does not count against it. */
    void connected() {
        joined = true;
    }

    void joinFailed() {
        joined = false;
    }

    /** Ends the open cut with new audio. */
    void heal(long now) {
        end(OptionalLong.of(now));
    }

    /** Ends the open cut without any: the station has stopped. */
    void abandon() {
        end(OptionalLong.empty());
    }

    /** Sends the cut that has ended, if one has. Call without the station's lock. */
    void send() {
        Cut cut = ended.getAndSet(null);
        if (cut != null) {
            stations.offer(cut);
        }
    }

    /** The open cut as it stands, or null. */
    Cut current() {
        return open ? cut(OptionalLong.empty()) : null;
    }

    private void end(OptionalLong at) {
        if (open) {
            open = false;
            ended.set(cut(at));
        }
    }

    private Cut cut(OptionalLong at) {
        return new Cut(station, number, startedAt, at, joined, speakers);
    }
}
