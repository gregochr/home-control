package org.gregochr.home.sonos.relay;

import java.net.InetAddress;
import java.util.OptionalLong;
import java.util.Set;

/**
 * One cut of a station's connection, as far as the relay can see it (docs/STEP-13.md section 6). It holds no address
 * of the station.
 *
 * @param station what stays the same for the station however often its object is made again
 *     ({@link RelayStation#identified}); never logged or sent
 * @param number the cut's number, unique within this run
 * @param startedAt the ticker reading at the last audio before the cut
 * @param endedAt the ticker reading at the first new audio after it; empty while the cut is open, and for one whose
 *     station stopped before any came
 * @param joined false if a new connection's audio could not be matched to the old, so that some was skipped
 * @param speakers the addresses that listened at any time during the cut
 */
public record Cut(Object station, long number, long startedAt, OptionalLong endedAt, boolean joined,
                  Set<InetAddress> speakers) {

    /** Copies the speakers. */
    public Cut {
        speakers = Set.copyOf(speakers);
    }

    @Override
    public String toString() {
        return "Cut[number=" + number + ", speakers=" + speakers.size() + "]";
    }
}
