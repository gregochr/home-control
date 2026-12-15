package org.gregochr.home.platform.core.state;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The state of one resource, as served in {@code GET /v1/state} and in {@code state} events.
 *
 * <p>Equality decides whether an update emits an event, so {@code reported} must be an immutable value with a
 * sensible {@code equals}, such as a record or an unmodifiable map.
 *
 * @param reported what the device last reported: a service-defined value, or null before the first report
 * @param desired the optimistic intent per command family, or null when there is none (an empty map is turned
 *     into null)
 * @param pendingCommandId the newest queued or running command, or null
 * @param ramp the ramp running or waiting on the resource, or null when there is none; owned by the platform, and
 *     every change to the other members keeps it (ADR-0033)
 */
public record ResourceState(Object reported, Map<String, Object> desired, String pendingCommandId, RampState ramp) {

    /** A resource nothing is known about: no report, no intent, no pending command, no ramp. */
    public static final ResourceState EMPTY = new ResourceState(null, null, null);

    /** Copies {@code desired} and turns an empty map into null. */
    public ResourceState {
        desired = desired == null || desired.isEmpty()
            ? null
            : Collections.unmodifiableMap(new LinkedHashMap<>(desired));
    }

    /**
     * Creates a state with no ramp, which is every state until a ramp is installed.
     *
     * @param reported what the device last reported, or null
     * @param desired the optimistic intent per command family, or null
     * @param pendingCommandId the newest queued or running command, or null
     */
    public ResourceState(Object reported, Map<String, Object> desired, String pendingCommandId) {
        this(reported, desired, pendingCommandId, null);
    }

    /**
     * Returns a copy with a new report.
     *
     * @param newReported the new reported value
     * @return the new state
     */
    public ResourceState withReported(Object newReported) {
        return new ResourceState(newReported, desired, pendingCommandId, ramp);
    }

    /**
     * Returns a copy with a new intent.
     *
     * @param newDesired the new desired map, or null for none
     * @return the new state
     */
    public ResourceState withDesired(Map<String, Object> newDesired) {
        return new ResourceState(reported, newDesired, pendingCommandId, ramp);
    }

    /**
     * Returns a copy with a new pending command.
     *
     * @param newPendingCommandId the newest queued or running command ID, or null for none
     * @return the new state
     */
    public ResourceState withPendingCommandId(String newPendingCommandId) {
        return new ResourceState(reported, desired, newPendingCommandId, ramp);
    }

    /**
     * Returns a copy with a new ramp.
     *
     * @param newRamp the ramp, or null for none
     * @return the new state
     */
    public ResourceState withRamp(RampState newRamp) {
        return new ResourceState(reported, desired, pendingCommandId, newRamp);
    }
}
