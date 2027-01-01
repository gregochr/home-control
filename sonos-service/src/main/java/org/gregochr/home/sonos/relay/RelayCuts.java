package org.gregochr.home.sonos.relay;

import java.util.List;
import java.util.Map;

/** Where the cuts of the stations are read, by whoever tells of them. Neither call waits for a station's audio. */
public interface RelayCuts {

    /**
     * The cuts of one station that ended and were not kept, the queue being full.
     *
     * @param count how many
     * @param first the ticker reading at which the first of them began
     * @param latest the ticker reading at which the latest of them began
     */
    record Dropped(int count, long first, long latest) {
    }

    /**
     * The cuts that have ended since the last call.
     *
     * @param cuts in the order they ended
     * @param dropped what was not kept, by {@link Cut#station()}
     */
    record Taken(List<Cut> cuts, Map<Object, Dropped> dropped) {

        /** Copies both. */
        public Taken {
            cuts = List.copyOf(cuts);
            dropped = Map.copyOf(dropped);
        }
    }

    /** The cuts that are open now. */
    List<Cut> openCuts();

    /** Takes the cuts that have ended; nothing once the relay is closed. */
    Taken takeCuts();
}
