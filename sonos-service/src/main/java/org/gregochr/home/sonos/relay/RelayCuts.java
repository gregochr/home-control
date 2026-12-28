package org.gregochr.home.sonos.relay;

import java.util.List;

/** Where the cuts of the stations are read, by whoever tells of them. Neither call waits for a station's audio. */
public interface RelayCuts {

    /**
     * The cuts that have ended since the last call.
     *
     * @param cuts in the order they ended
     * @param dropped how many more ended and were not kept, the queue being full
     */
    record Taken(List<Cut> cuts, int dropped) {

        /** Copies the cuts. */
        public Taken {
            cuts = List.copyOf(cuts);
        }
    }

    /** The cuts that are open now. */
    List<Cut> openCuts();

    /** Takes the cuts that have ended; nothing once the relay is closed. */
    Taken takeCuts();
}
