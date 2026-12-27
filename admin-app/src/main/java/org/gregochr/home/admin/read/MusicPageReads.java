package org.gregochr.home.admin.read;

import java.util.Objects;

/**
 * Everything the Music page reads. The other services' states are for the sidebar's dots.
 *
 * @param query what the search box was asked for
 * @param sonosState sonos-service's state
 * @param hueState hue-service's state
 * @param deckConfigured whether the owner set {@code admin.deck-url}
 * @param deck deck-adapter's health; ignored when {@code deckConfigured} is false
 * @param music music-service's health
 * @param data what music-service said
 */
public record MusicPageReads(MusicQuery query, Read<SonosState> sonosState, Read<HueState> hueState,
        boolean deckConfigured, Read<Health> deck, MusicHealth music, MusicData data) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public MusicPageReads {
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(sonosState, "sonosState");
        Objects.requireNonNull(hueState, "hueState");
        Objects.requireNonNull(deck, "deck");
        Objects.requireNonNull(music, "music");
        Objects.requireNonNull(data, "data");
    }
}
