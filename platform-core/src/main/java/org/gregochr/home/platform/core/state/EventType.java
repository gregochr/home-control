package org.gregochr.home.platform.core.state;

/** The four kinds of event on {@code GET /v1/events}. */
public enum EventType {
    /** Every resource's state; it opens each stream. */
    SNAPSHOT("snapshot"),
    /** The full state of one resource, never a delta. */
    STATE("state"),
    /** Something that happened and must not be merged, such as a doorbell ring. */
    OCCURRENCE("occurrence"),
    /** The outcome of a command. */
    COMMAND("command");

    private final String wire;

    EventType(String wire) {
        this.wire = wire;
    }

    /**
     * Returns the name used on the wire.
     *
     * @return for example {@code snapshot}
     */
    public String wire() {
        return wire;
    }
}
