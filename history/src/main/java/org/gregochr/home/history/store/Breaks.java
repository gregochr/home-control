package org.gregochr.home.history.store;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * What the store knows of why each stream's next gap happened. Not being able to write is blamed only for a service
 * that lost events by it: one whose own write failed, or, when the store could not write from its start, one that has
 * not been written since. The caller holds the lock.
 */
final class Breaks {

    private final Map<String, GapReason> reasons = new HashMap<>();
    private final Set<String> written = new HashSet<>();
    private boolean everWorked;
    private GapReason fromTheStart;

    GapReason why(String service) {
        GapReason reason = reasons.get(service);
        if (reason != null) {
            return reason;
        }
        return fromTheStart != null && !written.contains(service) ? fromTheStart : GapReason.UNKNOWN;
    }

    void unreadable(String service) {
        reasons.put(service, GapReason.UNREADABLE_EVENT);
    }

    /** A write failed; {@code service} lost an event or snapshot by it, or is null. */
    void failed(Trouble trouble, String service) {
        GapReason reason = switch (trouble) {
            case DISK_LOW -> GapReason.DISK;
            case CANNOT_WRITE -> GapReason.CANNOT_WRITE;
            default -> null;
        };
        if (reason != null) {
            if (!everWorked) {
                fromTheStart = reason;
            }
            if (service != null) {
                reasons.put(service, reason);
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

    /** A heartbeat was committed, so the stream resumed and not writing cost it nothing more. */
    void resumed(String service) {
        reasons.remove(service, GapReason.DISK);
        reasons.remove(service, GapReason.CANNOT_WRITE);
        written.add(service);
    }
}
