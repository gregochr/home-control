package org.gregochr.home.deck.events;

/**
 * The music service's {@code library/home}.
 *
 * @param online whether the service says it is online, or null
 * @param list how the list stands, {@code ok}, {@code stale} or {@code incomplete}, or null
 */
public record MusicHomeView(Boolean online, String list) implements View {
}
