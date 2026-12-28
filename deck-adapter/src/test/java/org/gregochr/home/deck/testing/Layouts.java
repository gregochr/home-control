package org.gregochr.home.deck.testing;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.deck.deck.DeckLayout;

/** Checked layouts with placeholder keys for tests. */
public final class Layouts {

    private Layouts() {
    }

    /** One Sonos room (lounge and bed1), Hue room lounge, zone guest_room and the two scenes. */
    public static DeckLayout sample() {
        return of(List.of("lounge", "bed1"), List.of("lounge"), List.of("guest_room"),
            List.of("lounge_relax", "guest_room_relax"));
    }

    /** A layout of the given keys, with the standard URLs, client id and periods. */
    public static DeckLayout of(List<String> sonosRooms, List<String> hueRooms, List<String> hueZones,
            List<String> hueScenes) {
        return DeckLayout.parse(new DeckLayout.Raw("http://127.0.0.1:8000", "http://127.0.0.1:8781",
            "http://127.0.0.1:8782", "deck", Duration.ofSeconds(60), Duration.ofSeconds(15), sonosRooms, hueRooms,
            hueZones, hueScenes, "", List.of()));
    }

    /** A layout that follows the music service and shows only these entries. */
    public static DeckLayout music(String... entries) {
        return DeckLayout.parse(new DeckLayout.Raw("http://127.0.0.1:8000", "http://127.0.0.1:8781",
            "http://127.0.0.1:8782", "deck", Duration.ofSeconds(60), Duration.ofSeconds(15), List.of(), List.of(),
            List.of(), List.of(), "http://127.0.0.1:8785", List.of(entries)));
    }

    /** The sample layout with another Companion URL. */
    public static DeckLayout withCompanion(String companionUrl) {
        return DeckLayout.parse(new DeckLayout.Raw(companionUrl, "http://127.0.0.1:8781", "http://127.0.0.1:8782",
            "deck", Duration.ofSeconds(60), Duration.ofSeconds(15), List.of("lounge", "bed1"), List.of("lounge"),
            List.of("guest_room"), List.of("lounge_relax", "guest_room_relax"), "", List.of()));
    }
}
