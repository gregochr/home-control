package org.gregochr.home.sonos.room;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;

/**
 * For each player, the station by its number that this service last loaded it with: the address, what it was called,
 * and whether the speaker has said it holds it. Both what state says of it (a play by number names no favourite) and
 * what a later load of the same music is called belong to that one load, so they are kept together and end together.
 *
 * <p>A record is written before the load is sent, so that no report of the load can come before it, and is taken back
 * only if the outcome says nothing was loaded. Until the speaker has reported the address, other media says nothing:
 * it is what the load replaces, or a late report of an earlier load. After that, other media ends the record, as a
 * room's intent ends (docs/STEP-11.md 3.5). A player that joins another group takes its leader's title and no mark:
 * whoever takes the music over calls it what it was called, and names a favourite of its address again.
 *
 * <p>All in memory, one record for each player at most; a title is a caller's text and an address can carry a token,
 * so no text of this class shows either. Every method is quick and calls nothing, so it may be asked under any lock.
 */
public final class LoadRecords {

    /** What a player that follows another reports it is loaded with: its leader, not any media. */
    private static final String FOLLOWS = "x-rincon:";

    private static final class Load {
        private String address;
        private final String number;
        private final String title;
        /** Whether state is to name no favourite: the player was loaded as it leads, not only as a follower. */
        private final boolean mark;
        private boolean seen;

        private Load(String address, String number, String title, boolean mark, boolean seen) {
            this.address = address;
            this.number = number;
            this.title = title;
            this.mark = mark;
            this.seen = seen;
        }

        private Load joinedBy() {
            return new Load(address, number, title, false, seen);
        }
    }

    private final Map<PlayerId, Load> loads = new HashMap<>();
    private final Map<PlayerId, String> reports = new HashMap<>();
    /** Whom each player of the last household read followed. */
    private final Map<PlayerId, PlayerId> leaders = new HashMap<>();
    private final Set<Writing> pending = new HashSet<>();

    /** A load on its way: its records are in place, and what they replaced is kept until its outcome is known. */
    public final class Writing {
        private final PlayerId coordinator;
        private final Map<PlayerId, Load> before = new HashMap<>();
        private final Map<PlayerId, Load> written = new HashMap<>();

        private Writing(PlayerId coordinator) {
            this.coordinator = coordinator;
        }

        /**
         * The speaker is given another address of the same load: the station's own, after the relay's.
         *
         * @param address the address
         */
        public void addressed(String address) {
            synchronized (LoadRecords.this) {
                written.values().forEach(load -> {
                    load.address = address;
                    load.seen = false;
                });
            }
        }

        /** The load is out, or may still arrive: the records stay. */
        public void loaded() {
            synchronized (LoadRecords.this) {
                pending.remove(this);
                // Loading the address a player already reports brings no new report.
                written.forEach((player, load) -> load.seen |= same(load.address, reports.get(coordinator)));
            }
        }

        /**
         * Nothing was loaded: what was there is there still, unless a report has ended it meanwhile.
         *
         * @return whether a record is back that the load had put aside
         */
        public boolean nothingLoaded() {
            synchronized (LoadRecords.this) {
                pending.remove(this);
                boolean back = false;
                for (PlayerId player : players()) {
                    if (loads.get(player) == written.get(player)) {
                        put(loads, player, before.get(player));
                        back |= before.containsKey(player);
                    }
                }
                return back;
            }
        }

        private Set<PlayerId> players() {
            Set<PlayerId> players = new LinkedHashSet<>(before.keySet());
            players.addAll(written.keySet());
            return players;
        }
    }

    /** The favourite of the last browse with this hashed id, if it is listed at this URI. */
    static Optional<Favourite> listed(List<Favourite> favourites, String favouriteId, String uri) {
        return favourites.stream().filter(found -> FavouriteIds.of(found.id()).equals(favouriteId)
            && uri.equals(found.uri())).findFirst();
    }

    /** The first favourite of the last browse that is of a station, whose title and picture a play of it borrows. */
    static Optional<Favourite> favouriteOf(List<Favourite> favourites, String number) {
        return favourites.stream().filter(found -> GlobalPlayer.read(found.uri())
            .filter(item -> item.id().equals(number)).isPresent()).findFirst();
    }

    /**
     * Notes a load before it is sent.
     *
     * @param coordinator the player that is sent it; those that follow it are given it too
     * @param station the station loaded by its number, or null for anything else
     * @param address the address sent, or null for anything else
     * @return the load on its way, to be told its outcome
     */
    public synchronized Writing writing(PlayerId coordinator, Favourite station, String address) {
        Objects.requireNonNull(coordinator, "coordinator");
        Writing writing = new Writing(coordinator);
        for (PlayerId player : withFollowers(coordinator)) {
            Load load = station == null ? null
                : new Load(address, station.id(), station.title(), player.equals(coordinator), false);
            put(writing.before, player, loads.get(player));
            put(writing.written, player, load);
            put(loads, player, load);
        }
        pending.add(writing);
        return writing;
    }

    /**
     * Takes what a player says it is loaded with.
     *
     * @param player the player
     * @param address the address it reports, or null if the report says nothing of it
     */
    synchronized void reported(PlayerId player, String address) {
        if (address == null || address.startsWith(FOLLOWS)) {
            return;
        }
        reports.put(player, address);
        // Those that follow it hold what it holds, and report only that they follow.
        for (PlayerId each : withFollowers(player)) {
            heard(loads, each, address);
            pending.forEach(writing -> heard(writing.before, each, address));
        }
    }

    /** Takes the household as it is grouped now. */
    synchronized void grouped(Topology topology) {
        topology.groups().stream().filter(group -> group.coordinator() != null)
            .forEach(group -> group.members().forEach(player -> {
                PlayerId leader = group.coordinator();
                PlayerId before = leaders.put(player, leader);
                if (!leader.equals(player) && !leader.equals(before)) {
                    Load load = loads.get(leader);
                    put(loads, player, load == null ? null : load.joinedBy());
                }
            }));
    }

    /** Whether the player leads a station loaded by its number and the address is one of that station's. */
    synchronized boolean byNumber(PlayerId player, String address) {
        Load load = loads.get(player);
        return load != null && load.mark && address != null
            && (RelayUris.favouriteId(address).filter(load.number::equals).isPresent()
                || GlobalPlayer.read(address).filter(item -> item.id().equals(load.number)).isPresent());
    }

    /**
     * A station as a player is to be given it again.
     *
     * @param player the player that leads the group
     * @param station the station as it would be loaded
     * @return it under the title the player was given it with, else unchanged
     */
    public synchronized Favourite titled(PlayerId player, Favourite station) {
        Load load = loads.get(player);
        return load == null || !load.number.equals(station.id()) ? station
            : GlobalPlayer.station(station.id(), load.title, station.artUri());
    }

    /** The player and those that followed it at the last household read. */
    private List<PlayerId> withFollowers(PlayerId coordinator) {
        List<PlayerId> players = new ArrayList<>(List.of(coordinator));
        leaders.forEach((player, leader) -> {
            if (leader.equals(coordinator) && !player.equals(coordinator)) {
                players.add(player);
            }
        });
        return players;
    }

    private static void heard(Map<PlayerId, Load> loads, PlayerId player, String address) {
        Load load = loads.get(player);
        if (load == null) {
            return;
        }
        if (same(load.address, address)) {
            load.seen = true;
        } else if (load.seen) {
            loads.remove(player);
        }
    }

    private static boolean same(String loaded, String reported) {
        return reported != null && RelayUris.sameMedia(loaded, reported);
    }

    private static void put(Map<PlayerId, Load> loads, PlayerId player, Load load) {
        if (load == null) {
            loads.remove(player);
        } else {
            loads.put(player, load);
        }
    }

    @Override
    public synchronized String toString() {
        return "LoadRecords[players=" + loads.size() + "]";
    }
}
