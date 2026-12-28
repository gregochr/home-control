package org.gregochr.home.deck.events;

import org.gregochr.home.platform.core.media.MusicItem;

/**
 * An entry of the owner's music list, {@code entries/{key}}. An entry that could not be read whole has no item, so
 * that the deck leaves what it shows alone instead of showing part of it.
 *
 * @param gone true if the entry has been taken out of the list
 * @param name what the entry is called, or null
 * @param item what it plays, checked against the provider's patterns, or null
 * @param shuffle whether to shuffle, or null if the list does not say
 */
public record MusicEntryView(boolean gone, String name, MusicItem item, Boolean shuffle) implements View {
}
