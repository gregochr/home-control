package org.gregochr.home.admin.view;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.admin.read.Health;
import org.gregochr.home.admin.read.HueState;
import org.gregochr.home.admin.read.MusicHealth;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.SonosState;

/**
 * The sidebar's dots, which every page shows the same way: each service's dot comes from its status resource (online,
 * offline, or unreachable when the read failed), and the deck adapter's and the music service's from their health,
 * since neither has a device. A service the owner has not set up has no dot.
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
     * @param music music-service's health
     * @return the dots, Sonos, Hue, then the deck and the music service when they are configured
     */
    static List<Dot> of(Read<SonosState> sonos, Read<HueState> hue, boolean deckConfigured, Read<Health> deck,
            MusicHealth music) {
        List<Dot> dots = new ArrayList<>();
        dots.add(sonos instanceof Read.Got<SonosState> got ? dot(SONOS, got.value().home().online())
            : unreachable(SONOS));
        dots.add(hue instanceof Read.Got<HueState> got ? dot(HUE, got.value().home().online()) : unreachable(HUE));
        if (deckConfigured) {
            dots.add(healthDot("Deck", deck));
        }
        if (music.configured()) {
            dots.add(healthDot("Music", music.health()));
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

    private static Dot healthDot(String name, Read<Health> read) {
        if (read instanceof Read.Got<Health> got) {
            return got.value().up() ? Dot.of(name, Tone.GOOD, "Up") : Dot.of(name, Tone.BAD, "Down");
        }
        return unreachable(name);
    }
}
