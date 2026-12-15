package org.gregochr.home.platform.core.state;

/** The final outcome of a command, as carried by a {@code command} event. */
public enum CommandEventStatus {
    /** The device did what was asked. */
    SUCCEEDED("succeeded"),
    /** The command failed; the event carries a problem. */
    FAILED("failed"),
    /** The command waited too long and was dropped. */
    DROPPED_STALE("dropped_stale"),
    /** It was running when the service shut down; the device may or may not have applied it. */
    ABANDONED("abandoned"),
    /** A later command of the same family replaced it before it ran. */
    SUPERSEDED("superseded"),
    /** It was folded into another command. */
    MERGED("merged"),
    /** A long-running command (a ramp) was stopped before its end; the event carries {@code cancelReason}. */
    CANCELLED("cancelled");

    private final String wire;

    CommandEventStatus(String wire) {
        this.wire = wire;
    }

    /**
     * Returns the name used on the wire.
     *
     * @return for example {@code dropped_stale}
     */
    public String wire() {
        return wire;
    }
}
