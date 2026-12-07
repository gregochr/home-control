package org.gregochr.home.hue.catalogue;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The snapshots of rooms and zones (PLAN 6.6, owner O20): one per group, in memory only. They are keyed by the
 * group's Hue id, not its key, so a rename keeps them. A new snapshot replaces the old one, a restore leaves it, and
 * a restart loses it.
 */
public final class Snapshots {

    private final Map<String, Snapshot> byGroup = new ConcurrentHashMap<>();

    /**
     * Keeps a group's snapshot, replacing any earlier one.
     *
     * @param groupHueId the group's Hue id
     * @param snapshot the snapshot
     */
    public void put(String groupHueId, Snapshot snapshot) {
        byGroup.put(groupHueId, snapshot);
    }

    /**
     * Finds a group's snapshot.
     *
     * @param groupHueId the group's Hue id
     * @return the snapshot, or empty if none was taken since the service started
     */
    public Optional<Snapshot> get(String groupHueId) {
        return Optional.ofNullable(byGroup.get(groupHueId));
    }

    /**
     * Returns when a group's snapshot was taken.
     *
     * @param groupHueId the group's Hue id
     * @return the time, or null if the group has none
     */
    public Instant at(String groupHueId) {
        Snapshot snapshot = byGroup.get(groupHueId);
        return snapshot == null ? null : snapshot.at();
    }
}
