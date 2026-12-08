package org.gregochr.home.deck.events;

/**
 * Hue's {@code bridge/home}.
 *
 * @param online whether the service says the bridge is online, or null if unknown
 */
public record HueHomeView(Boolean online) implements View {

    /** Nothing known. */
    public static final HueHomeView UNKNOWN = new HueHomeView(null);
}
