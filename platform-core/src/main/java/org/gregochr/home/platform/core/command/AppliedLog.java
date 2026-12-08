package org.gregochr.home.platform.core.command;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.gregochr.home.platform.core.ResourceId;

/**
 * The acceptance sequence of the newest command of each family that has applied something to each resource. A command
 * that reaches the device late, after a newer one of its family already applied there, would undo the newer one's
 * intent; this is how it finds that out. One number is kept per resource and family, so it is bounded by them.
 */
final class AppliedLog {

    private record Key(ResourceId resource, CommandFamily family) {
    }

    private final Map<Key, Long> newest = new ConcurrentHashMap<>();

    /** Notes that a command with this sequence applied something; an older sequence never lowers the number. */
    void record(ResourceId resource, CommandFamily family, long sequence) {
        newest.merge(new Key(resource, family), sequence, Math::max);
    }

    /** Tells whether a command accepted after {@code sequence} has already applied something. */
    boolean newerApplied(ResourceId resource, CommandFamily family, long sequence) {
        Long found = newest.get(new Key(resource, family));
        return found != null && found > sequence;
    }
}
