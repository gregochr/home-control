package org.gregochr.home.deck.events;

/** The services the adapter follows; the music service only when it is configured. */
public enum ServiceName {

    /** The Hue service. */
    HUE("hue"),

    /** The Sonos service. */
    SONOS("sonos"),

    /** The music service, which holds the owner's list of things to play. */
    MUSIC("music");

    private final String wire;

    ServiceName(String wire) {
        this.wire = wire;
    }

    /**
     * Returns the service's name as it appears in logs, thread names and variable names.
     *
     * @return {@code hue}, {@code sonos} or {@code music}
     */
    public String wire() {
        return wire;
    }
}
