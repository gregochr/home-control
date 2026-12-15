package org.gregochr.home.hue.catalogue;

import java.time.Instant;

import org.gregochr.home.platform.core.state.ReportsOnline;

/**
 * The reported state of a room or zone (PLAN 6.1). {@code brightness} and {@code activeScene} are null, and shown
 * as null, when the group has no dimmable lights or no single active scene.
 *
 * @param id the group's opaque id
 * @param online the platform's member: whether commands to the bridge can work (the bridge's usable flag)
 * @param on whether the group's lights are on, from its grouped light
 * @param brightness the grouped light's brightness in percent, two decimals
 * @param mirek the rounded mean colour temperature of the group's lit lights that show one, or null; approximate
 *     (see {@link StateProjector}), and never part of settle matching (STEP-9 2.6, D23)
 * @param activeScene the key of the one active scene in the group, or null
 * @param snapshotAt when the group's snapshot was taken (PLAN 6.6), or null if it has none, which tells a client
 *     that a restart lost it
 */
public record GroupState(String id, boolean online, Boolean on, Double brightness, Integer mirek,
        String activeScene, Instant snapshotAt) implements ReportsOnline {
}
