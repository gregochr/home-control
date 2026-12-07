package org.gregochr.home.sonos.room;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Finds the keys that changed while the device stayed the same. */
final class CatalogueDiff {

    /**
     * One key that changed.
     *
     * @param kind {@code rooms} or {@code favourites}
     * @param from the old key
     * @param to the new key
     */
    record Rename(String kind, String from, String to) {
    }

    private CatalogueDiff() {
    }

    static List<Rename> renames(Catalogue before, Catalogue after) {
        List<Rename> renames = new ArrayList<>();
        collect("rooms", before.rooms(), after.rooms(), Catalogue.RoomEntry::id, room -> room.key().value(),
            renames);
        collect("favourites", before.favourites(), after.favourites(), Catalogue.FavouriteEntry::id,
            favourite -> favourite.key().value(), renames);
        return renames;
    }

    private static <T> void collect(String kind, List<T> before, List<T> after, Function<T, String> id,
                                    Function<T, String> key, List<Rename> into) {
        Map<String, String> was = new HashMap<>();
        before.forEach(entry -> was.put(id.apply(entry), key.apply(entry)));
        for (T entry : after) {
            String old = was.get(id.apply(entry));
            if (old != null && !old.equals(key.apply(entry))) {
                into.add(new Rename(kind, old, key.apply(entry)));
            }
        }
    }
}
