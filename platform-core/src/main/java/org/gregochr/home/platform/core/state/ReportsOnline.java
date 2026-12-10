package org.gregochr.home.platform.core.state;

/**
 * A reported state that carries the platform's {@code online} member (PLAN 3.4). {@code online} means "commands to
 * this resource can work": every veto the service knows of is folded into it, and the specific flags stay beside it
 * as diagnostics. A service's availability check and its reported {@code online} read one source, so a command that
 * gets 503 is never shown as online. The other reserved member, {@code gone}, is carried by {@link GoneState}; a
 * state without it means "not gone".
 */
public interface ReportsOnline {

    /**
     * Tells whether commands to the resource can work.
     *
     * @return true if they can
     */
    boolean online();
}
