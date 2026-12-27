package org.gregochr.home.admin.read;

import java.util.Objects;

/**
 * Everything the Commands page reads, so a service that fails costs the page only its own parts.
 *
 * @param query what the page was asked for
 * @param sonos sonos-service's parts
 * @param hue hue-service's parts
 * @param deckConfigured whether the owner set {@code admin.deck-url}
 * @param deck deck-adapter's health; ignored when {@code deckConfigured} is false
 * @param detail the one command asked for by id, from the service the query names; missing when none was asked for
 * @param music what music-service's card and dot show
 */
public record CommandsReads(CommandsQuery query, ServiceCommands<SonosState, SonosStatus> sonos,
        ServiceCommands<HueState, HueStatus> hue, boolean deckConfigured, Read<Health> deck, Read<Outcome> detail,
        MusicStatusReads music) {

    /** The reason of a read the page did not ask for. */
    public static final String NOT_READ = "not read";

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public CommandsReads {
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(sonos, "sonos");
        Objects.requireNonNull(hue, "hue");
        Objects.requireNonNull(deck, "deck");
        Objects.requireNonNull(detail, "detail");
        Objects.requireNonNull(music, "music");
    }
}
