package org.gregochr.home.admin.read;

import java.util.Objects;

/**
 * Everything the Devices page reads, one {@link Read} each, so a service that fails costs the page only its own part.
 *
 * @param sonosState sonos-service's state
 * @param sonosCatalogue sonos-service's catalogue, for names
 * @param hueState hue-service's state
 * @param hueCatalogue hue-service's catalogue, for names
 * @param deckConfigured whether the owner set {@code admin.deck-url}
 * @param deck deck-adapter's health; ignored when {@code deckConfigured} is false
 * @param music music-service's health, for its dot
 */
public record DevicesReads(Read<SonosState> sonosState, Read<Catalogue> sonosCatalogue, Read<HueState> hueState,
        Read<Catalogue> hueCatalogue, boolean deckConfigured, Read<Health> deck, MusicHealth music) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a read is null
     */
    public DevicesReads {
        Objects.requireNonNull(sonosState, "sonosState");
        Objects.requireNonNull(sonosCatalogue, "sonosCatalogue");
        Objects.requireNonNull(hueState, "hueState");
        Objects.requireNonNull(hueCatalogue, "hueCatalogue");
        Objects.requireNonNull(deck, "deck");
        Objects.requireNonNull(music, "music");
    }
}
