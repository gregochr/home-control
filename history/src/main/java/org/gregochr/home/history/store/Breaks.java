package org.gregochr.home.history.store;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * What the store knows of why each stream's next gap happened. The disk is blamed only for a service that lost events
 * by it: one whose own write failed, or, when the store could not write from its start, one that has not been written
 * since. The caller holds the lock.
 */
final class Breaks {

    private final Map<String, GapReason> reasons = new HashMap<>();
    private final Set<String> written = new HashSet<>();
    private boolean everWorked;
    private boolean lowFromTheStart;

    GapReason why(String service) {
        GapReason reason = reasons.get(service);
        if (reason != null) {
            return reason;
        }
        return lowFromTheStart && !written.contains(service) ? GapReason.DISK : GapReason.UNKNOWN;
    }

    void unreadable(String service) {
        reasons.put(service, GapReason.UNREADABLE_EVENT);
    }

    /** A write failed; {@code service} lost an event or snapshot by it, or is null. */
    void failed(Trouble trouble, String service) {
        if (trouble == Trouble.DISK_LOW) {
            lowFromTheStart |= !everWorked;
            if (service != null) {
                reasons.put(service, GapReason.DISK);
            }
        }
    }

    void worked() {
        everWorked = true;
    }

    /** An event or snapshot of the service was committed: what was wrong before it is over. */
    void stored(String service) {
        reasons.remove(service);
        written.add(service);
    }

    /** A heartbeat was committed, so the stream resumed and the disk cost it nothing more. */
    void resumed(String service) {
        reasons.remove(service, GapReason.DISK);
        written.add(service);
    }
}
