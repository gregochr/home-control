package org.gregochr.home.platform.core.state;

/**
 * What a resource reports once it has left the device: its last id, offline, and {@code gone: true}, and nothing
 * else. {@code gone: true} means "left, commands get 404". The platform never unregisters a resource, so the state
 * stays until the service restarts (STEP-3, "Registration"), and a resource that comes back reports a live state
 * again.
 *
 * @param id the id the resource had
 * @param online always false
 * @param gone always true
 */
public record GoneState(String id, boolean online, boolean gone) implements ReportsOnline {

    /**
     * Returns the state of a resource that has gone.
     *
     * @param id the id the resource had
     * @return the state
     */
    public static GoneState of(String id) {
        return new GoneState(id, false, true);
    }
}
