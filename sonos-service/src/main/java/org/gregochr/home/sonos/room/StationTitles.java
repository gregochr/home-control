package org.gregochr.home.sonos.room;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.PlayerId;

/**
 * What a station played by its number was called when it was loaded, so that every later load of the same music (a
 * move to the relay or off it, a recovery, a hand-back) calls it the same. A title belongs to a load: it is kept for
 * each player that was given it, and a player that joined later takes the station's latest. Identity and state never
 * depend on it. All in memory and bounded; a title is a caller's text, so no text of this class shows one.
 */
public final class StationTitles {

    /** More than every room of a household times the stations it is likely to have been given. */
    static final int MOST = 64;

    private record Load(PlayerId player, String number) {
    }

    private final Map<Load, String> titles = new LinkedHashMap<>();

    /**
     * Notes what the players of a group were given.
     *
     * @param players the group's members
     * @param station the station as it was loaded
     */
    public synchronized void loaded(Collection<PlayerId> players, Favourite station) {
        for (PlayerId player : players) {
            Load load = new Load(Objects.requireNonNull(player, "player"), station.id());
            titles.remove(load);
            titles.put(load, station.title());
        }
        while (titles.size() > MOST) {
            titles.remove(titles.keySet().iterator().next());
        }
    }

    /**
     * A station as a player is to be given it again.
     *
     * @param player the player that leads the group
     * @param station the station as it would be loaded
     * @return it under the title the player was given it with, else the latest any player was, else unchanged
     */
    public synchronized Favourite titled(PlayerId player, Favourite station) {
        String title = titles.get(new Load(player, station.id()));
        if (title == null) {
            for (Map.Entry<Load, String> entry : titles.entrySet()) {
                if (entry.getKey().number().equals(station.id())) {
                    title = entry.getValue();
                }
            }
        }
        return title == null ? station : GlobalPlayer.station(station.id(), title, station.artUri());
    }
}
