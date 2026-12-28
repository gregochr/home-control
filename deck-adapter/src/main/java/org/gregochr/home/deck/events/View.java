package org.gregochr.home.deck.events;

/**
 * One resource as the mirror keeps it: only the few fields the deck shows, decoded, never a JSON tree. A field the
 * service did not send, or sent with an unexpected type, is null ("unknown").
 */
public sealed interface View permits HueGroupView, HueHomeView, SonosRoomView, SonosHomeView,
        MusicEntryView, MusicHomeView {
}
