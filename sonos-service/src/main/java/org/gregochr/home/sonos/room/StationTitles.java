package org.gregochr.home.sonos.room;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;

/**
 * What a station played by its number was called when it was loaded, so that every later load of the same music (a
 * move to the relay or off it, a recovery, a hand-back) calls it the same. A title belongs to a load: a player has
 * one while it is loaded with it, forgets it when it is loaded with something else, and takes its leader's when it
 * joins another group, so that whoever takes the music over calls it what it was called. Identity and state never
 * depend on it. All in memory, one for each player at most; a title is a caller's text, so no text of this class shows
 * one.
 */
public final class StationTitles {

    private record Load(String number, String title) {
    }

    private final Map<PlayerId, Load> titles = new HashMap<>();
    /** Whom each player of the last household read followed. */
    private final Map<PlayerId, PlayerId> leaders = new HashMap<>();

    /**
     * Notes what the players of a group were given.
     *
     * @param players the group's members
     * @param station the station as it was loaded, or null if it was something else
     */
    public synchronized void loaded(Collection<PlayerId> players, Favourite station) {
        for (PlayerId player : players) {
            Objects.requireNonNull(player, "player");
            if (station == null) {
                titles.remove(player);
            } else {
                titles.put(player, new Load(station.id(), station.title()));
            }
        }
    }

    /**
     * Takes what a player says it is loaded with: a change to other media ends its title. One that follows another
     * player says nothing of what it was given.
     *
     * @param player the player
     * @param before what it was loaded with, or null if nothing is known
     * @param now what it says now
     * @param ownLoadRelayed whether the last load of it by this service put it on the relay, so that the station's
     *     own address in the place of the relay's is someone else's load
     */
    public synchronized void reported(PlayerId player, String before, String now, boolean ownLoadRelayed) {
        Load load = titles.get(player);
        if (load != null && RelayUris.leftStation(load.number(), before, now, ownLoadRelayed)) {
            titles.remove(player);
        }
    }

    /**
     * Takes the household as it is grouped now.
     *
     * @param topology the household
     */
    public synchronized void grouped(Topology topology) {
        topology.groups().stream().filter(group -> group.coordinator() != null)
            .forEach(group -> group.members().forEach(player -> {
                PlayerId leader = group.coordinator();
                PlayerId before = leaders.put(player, leader);
                if (!leader.equals(player) && !leader.equals(before)) {
                    Load load = titles.get(leader);
                    if (load == null) {
                        titles.remove(player);
                    } else {
                        titles.put(player, load);
                    }
                }
            }));
    }

    /**
     * A station as a player is to be given it again.
     *
     * @param player the player that leads the group
     * @param station the station as it would be loaded
     * @return it under the title the player was given it with, else unchanged
     */
    public synchronized Favourite titled(PlayerId player, Favourite station) {
        Load load = titles.get(player);
        return load == null || !load.number().equals(station.id()) ? station
            : GlobalPlayer.station(station.id(), load.title(), station.artUri());
    }
}
