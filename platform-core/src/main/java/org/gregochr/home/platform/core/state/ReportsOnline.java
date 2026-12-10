package org.gregochr.home.platform.core.state;

/**
 * A reported state that carries the platform's {@code online} member (PLAN 3.4). {@code online} means "commands to
 * this resource's own device can work": every veto the service knows of is folded into it, and the specific flags
 * stay beside it as diagnostics. A service's check at enqueue follows the same rule. It is not one guarantee: a
 * command that also needs another resource (a group's coordinator, named members) can get 503 for that resource.
 * The other reserved member, {@code gone}, is carried by {@link GoneState}; a state without it means "not gone".
 */
public interface ReportsOnline {

    /**
     * Tells whether commands to the resource's own device can work.
     *
     * @return true if they can
     */
    boolean online();
}
