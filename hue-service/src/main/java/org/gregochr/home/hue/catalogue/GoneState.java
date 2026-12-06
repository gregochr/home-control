package org.gregochr.home.hue.catalogue;

/**
 * What a room or zone reports once it has left the bridge: its last id, offline, and {@code gone: true}, and nothing
 * else. The platform never unregisters a resource, so it stays until the service restarts (STEP-3, "Registration").
 *
 * @param id the id the group had
 * @param online always false
 * @param gone always true
 */
public record GoneState(String id, boolean online, boolean gone) {

    /**
     * Returns the state of a group that has gone.
     *
     * @param id the id the group had
     * @return the state
     */
    public static GoneState of(String id) {
        return new GoneState(id, false, true);
    }
}
