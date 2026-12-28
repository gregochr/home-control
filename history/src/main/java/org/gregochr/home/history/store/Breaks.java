package org.gregochr.home.history.store;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * What the store knows of why each stream's next gap happened. A service's own loss comes first: a failed write of its
 * own, or an event passed over. Then why its stream was paused though it lost nothing; then, when the store could not
 * write from its start, that, for a service not written since. The caller holds the lock.
 */
final class Breaks {

    private final Map<String, GapReason> reasons = new HashMap<>();
    private final Set<String> written = new HashSet<>();
    private final Map<String, GapReason> pauses = new HashMap<>();
    /** The services of which a connection has been heard and has not ended. */
    private final Set<String> connected = new HashSet<>();
    /** The services paused during a connection that has not ended: its heartbeats are from before the pause. */
    private final Set<String> pausedWhileConnected = new HashSet<>();
    private boolean everWorked;
    private GapReason fromTheStart;

    GapReason why(String service) {
        GapReason reason = reasons.get(service);
        if (reason == null) {
            reason = pauses.get(service);
        }
        if (reason != null) {
            return reason;
        }
        return fromTheStart != null && !written.contains(service) ? fromTheStart : GapReason.UNKNOWN;
    }

    /**
     * An event of the service was not taken. A fault stands until the next commit: the follower calls a skipped
     * event unreadable too, straight after.
     */
    void passedOver(String service, GapReason reason) {
        reasons.merge(service, reason, (before, now) -> before == GapReason.FAULT ? before : now);
    }

    /** Something of a connection of the service was heard. */
    void connected(String service) {
        connected.add(service);
    }

    /**
     * The service's connection ended.
     *
     * @return whether a pause's reason waits for the next connection
     */
    boolean ended(String service) {
        connected.remove(service);
        pausedWhileConnected.remove(service);
        return pauses.containsKey(service);
    }

    /** The service's stream is being paused; a trouble that names no reason changes nothing. */
    void pausing(String service, Trouble trouble) {
        GapReason reason = named(trouble);
        if (reason != null) {
            pauses.put(service, reason);
            if (connected.contains(service)) {
                pausedWhileConnected.add(service);
            }
        }
    }

    /** A write failed; {@code service} lost an event or snapshot by it, or is null. */
    void failed(Trouble trouble, String service) {
        GapReason reason = named(trouble);
        if (reason != null) {
            if (!everWorked) {
                fromTheStart = reason;
            }
            if (service != null) {
                reasons.put(service, reason);
            }
        }
    }

    /** Forgets why the stream was paused, unless what says so is of the connection that was paused. */
    private void endPause(String service) {
        if (!pausedWhileConnected.contains(service)) {
            pauses.remove(service);
        }
    }

    private static GapReason named(Trouble trouble) {
        return switch (trouble) {
            case DISK_LOW -> GapReason.DISK;
            case CANNOT_WRITE -> GapReason.CANNOT_WRITE;
            default -> null;
        };
    }

    void worked() {
        everWorked = true;
    }

    /**
     * An event or snapshot of the service was committed: what was wrong before it is over. But one committed by a
     * connection that was being paused, as a pause lets a running one finish, shows nothing of what follows.
     */
    void stored(String service) {
        reasons.remove(service);
        endPause(service);
        written.add(service);
    }

    /**
     * A heartbeat was committed for a service that lost nothing, so its stream resumed and a store that could not
     * write from its start cost it nothing. Nor did a pause, once the heartbeat is of a connection that opened after
     * it.
     */
    void resumed(String service) {
        written.add(service);
        endPause(service);
    }
}
