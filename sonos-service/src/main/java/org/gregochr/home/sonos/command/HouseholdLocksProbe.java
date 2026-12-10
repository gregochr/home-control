package org.gregochr.home.sonos.command;

import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import org.gregochr.home.sonos.device.PlayerId;

/**
 * What the household locks' queues hold, for tests: they wait on a thread being parked at a lock instead of sleeping.
 * It only reads, takes no lock, and is made by {@link HouseholdLocks#probe()}.
 */
final class HouseholdLocksProbe {

    private final ReentrantReadWriteLock topology;
    private final Map<PlayerId, ReentrantLock> coordinators;
    private final Map<PlayerId, ReentrantLock> volumes;
    private final Map<PlayerId, ReentrantLock> volumeWrites;

    HouseholdLocksProbe(ReentrantReadWriteLock topology, Map<PlayerId, ReentrantLock> coordinators,
                        Map<PlayerId, ReentrantLock> volumes, Map<PlayerId, ReentrantLock> volumeWrites) {
        this.topology = topology;
        this.coordinators = coordinators;
        this.volumes = volumes;
        this.volumeWrites = volumeWrites;
    }

    /** Whether a thread is parked waiting for T. */
    boolean topologyHasQueuedThread(Thread thread) {
        return topology.hasQueuedThread(thread);
    }

    /** How many threads are parked waiting for T. */
    int topologyQueueLength() {
        return topology.getQueueLength();
    }

    /** Whether a thread is parked waiting for a player's coordinator lock. */
    boolean coordinatorHasQueuedThread(PlayerId player, Thread thread) {
        return hasQueued(coordinators, player, thread);
    }

    /** How many threads are parked waiting for a player's coordinator lock. */
    int coordinatorQueueLength(PlayerId player) {
        return length(coordinators, player);
    }

    /** Whether a thread is parked waiting for a player's volume lock. */
    boolean volumeHasQueuedThread(PlayerId player, Thread thread) {
        return hasQueued(volumes, player, thread);
    }

    /** How many threads are parked waiting for a player's volume lock. */
    int volumeQueueLength(PlayerId player) {
        return length(volumes, player);
    }

    /** How many threads are parked waiting for a player's volume-write lock. */
    int volumeWriteQueueLength(PlayerId player) {
        return length(volumeWrites, player);
    }

    private static boolean hasQueued(Map<PlayerId, ReentrantLock> locks, PlayerId player, Thread thread) {
        ReentrantLock lock = locks.get(player);
        return lock != null && lock.hasQueuedThread(thread);
    }

    private static int length(Map<PlayerId, ReentrantLock> locks, PlayerId player) {
        ReentrantLock lock = locks.get(player);
        return lock == null ? 0 : lock.getQueueLength();
    }
}
