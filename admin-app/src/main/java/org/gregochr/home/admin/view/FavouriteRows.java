package org.gregochr.home.admin.view;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.gregochr.home.admin.read.Catalogue;
import org.gregochr.home.admin.read.CatalogueEntry;

/** Builds the favourites' rows: every display rule of a favourite lives here, in Java, where the gates measure it. */
final class FavouriteRows {

    private static final String KIND = "favourites";
    private static final Map<String, String> TYPES = Map.of("radio", "Radio station", "playlist", "Playlist",
        "album", "Album", "artist", "Artist", "track", "Track", "container", "Container", "other", "Other");

    private FavouriteRows() {
    }

    /**
     * Builds the rows of a Sonos catalogue's favourites, by name.
     *
     * @param catalogue what the service listed
     * @return one row for each favourite
     */
    static List<FavouriteRow> of(Catalogue catalogue) {
        return catalogue.entries().stream().filter(entry -> KIND.equals(entry.kind())).map(FavouriteRows::row)
            .sorted(Comparator.comparing((FavouriteRow row) -> row.favName().toLowerCase(Locale.ROOT))
                .thenComparing(FavouriteRow::favKey))
            .toList();
    }

    private static FavouriteRow row(CatalogueEntry entry) {
        String name = entry.name().isEmpty() ? entry.key() : entry.name();
        boolean playable = !Boolean.FALSE.equals(entry.playable());
        boolean hasArt = !entry.art().isEmpty();
        return new FavouriteRow(name, Letters.of(name), entry.key(), type(entry.type()), playText(entry.playable()),
            playTone(entry.playable()), playable, "POST /v1/rooms/{room}/favourites/" + entry.key(), hasArt,
            hasArt ? Links.favouriteArt(entry.key(), entry.art()) : "");
    }

    private static String type(String type) {
        if (type.isEmpty()) {
            return "Unknown";
        }
        return TYPES.getOrDefault(type, type);
    }

    private static String playText(Boolean playable) {
        if (playable == null) {
            return "Unknown";
        }
        return playable ? "Playable" : "Can't be played";
    }

    private static String playTone(Boolean playable) {
        if (playable == null) {
            return Tone.WARN.css();
        }
        return playable ? Tone.GOOD.css() : Tone.OFF.css();
    }
}
