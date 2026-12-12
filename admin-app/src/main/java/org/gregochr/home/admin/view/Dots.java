package org.gregochr.home.admin.view;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.admin.read.Health;
import org.gregochr.home.admin.read.HueState;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.SonosState;

/**
 * The sidebar's dots, which every page shows the same way: each service's dot comes from its status resource (online,
 * offline, or unreachable when the read failed) and the deck adapter's from its health.
 */
final class Dots {

    private static final String SONOS = "Sonos";
    private static final String HUE = "Hue";

    private Dots() {
    }

    /**
     * Builds the dots.
     *
     * @param sonos sonos-service's state
     * @param hue hue-service's state
     * @param deckConfigured whether the owner set {@code admin.deck-url}
     * @param deck deck-adapter's health
     * @return the dots, Sonos, Hue and then the deck when it is configured
     */
    static List<Dot> of(Read<SonosState> sonos, Read<HueState> hue, boolean deckConfigured, Read<Health> deck) {
        List<Dot> dots = new ArrayList<>();
        dots.add(sonos instanceof Read.Got<SonosState> got ? dot(SONOS, got.value().home().online())
            : unreachable(SONOS));
        dots.add(hue instanceof Read.Got<HueState> got ? dot(HUE, got.value().home().online()) : unreachable(HUE));
        if (deckConfigured) {
            dots.add(deckDot(deck));
        }
        return dots;
    }

    private static Dot unreachable(String name) {
        return Dot.of(name, Tone.BAD, "Unreachable");
    }

    private static Dot dot(String name, Boolean online) {
        if (online == null) {
            return Dot.of(name, Tone.WARN, "Unknown");
        }
        return online ? Dot.of(name, Tone.GOOD, "Online") : Dot.of(name, Tone.BAD, "Offline");
    }

    private static Dot deckDot(Read<Health> read) {
        if (read instanceof Read.Got<Health> got) {
            return got.value().up() ? Dot.of("Deck", Tone.GOOD, "Up") : Dot.of("Deck", Tone.BAD, "Down");
        }
        return unreachable("Deck");
    }
}
