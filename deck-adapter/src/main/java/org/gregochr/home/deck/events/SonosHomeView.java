package org.gregochr.home.deck.events;

/**
 * Sonos's {@code household/home}.
 *
 * @param online whether the service says the household is online, or null if unknown
 */
public record SonosHomeView(Boolean online) implements View {

    /** Nothing known. */
    public static final SonosHomeView UNKNOWN = new SonosHomeView(null);
}
