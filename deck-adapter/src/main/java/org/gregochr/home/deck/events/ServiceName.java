package org.gregochr.home.deck.events;

/** The two device services the adapter follows. */
public enum ServiceName {

    /** The Hue service. */
    HUE("hue"),

    /** The Sonos service. */
    SONOS("sonos");

    private final String wire;

    ServiceName(String wire) {
        this.wire = wire;
    }

    /**
     * Returns the service's name as it appears in logs, thread names and variable names.
     *
     * @return {@code hue} or {@code sonos}
     */
    public String wire() {
        return wire;
    }
}
