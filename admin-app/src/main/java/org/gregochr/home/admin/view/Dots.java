package org.gregochr.home.admin.view;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.Health;
import org.gregochr.home.admin.read.HueState;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.SonosState;

/** The services' dots in every page's sidebar, from each service's status resource and the deck's health. */
final class Dots {

    private static final String SONOS = "Sonos";
    private static final String HUE = "Hue";

    private Dots() {
    }

    /**
     * Gives the dots.
     *
     * @param reads what the page read
     * @return Sonos, Hue, and the deck when the owner configured it
     */
    static List<Dot> of(DevicesReads reads) {
        List<Dot> dots = new ArrayList<>();
        dots.add(reads.sonosState() instanceof Read.Got<SonosState> got
            ? dot(SONOS, got.value().home().online()) : unreachable(SONOS));
        dots.add(reads.hueState() instanceof Read.Got<HueState> got
            ? dot(HUE, got.value().home().online()) : unreachable(HUE));
        if (reads.deckConfigured()) {
            dots.add(deckDot(reads.deck()));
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
