package org.gregochr.home.sonos.room;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;

/**
 * For each player, the last few addresses this service sent it, and for those of a station played by its number what
 * that station was called. The speaker's reports pick among them: what state says of an address, and what a later load
 * of the same station is called.
 *
 * <p>Every address is noted before it is sent, so that no report of it can come first; the relay's address and the
 * station's own are two addresses, also when one play sends both. An address is known by the media it names, as
 * {@link RelayUris#sameMedia} says, and where two loads name the same media the newest decides. A load whose outcome
 * says nothing was loaded takes its own note away and no other.
 *
 * <p>A player's own report of media none of its notes names ends the notes it has reported before; those not reported
 * yet stay, as they may still arrive. A note older than one that has been reported is kept for ten seconds more, for a
 * late report of it. A player that joins another group takes its leader's notes in place of its own, without their
 * say over the favourite: whoever takes the music over calls it what it was called, and names a favourite of its
 * address again.
 *
 * <p>All in memory, at most eight notes for each player; a title is a caller's text and an address can carry a token,
 * so no text of this class shows either. Every method is quick and calls nothing, so it may be asked under any lock.
 */
public final class LoadRecords {

    /** The most notes kept for a player: a press can take two, and presses can follow each other quickly. */
    static final int KEPT = 8;

    /** How long a note older than a reported one still matches a late report. */
    private static final long LATE_NANOS = Duration.ofSeconds(10).toNanos();

    /** What a player that follows another reports it is loaded with: its leader, not any media. */
    private static final String FOLLOWS = "x-rincon:";

    private static final class Note {
        private final String address;
        /** The station as it was sent, if it was played by its number; else null. */
        private final Favourite station;
        /** Whether state is to name no favourite: the player was loaded as it leads, not only as a follower. */
        private final boolean mark;
        private boolean seen;
        private long seenAt;

        private Note(String address, Favourite station, boolean mark) {
            this.address = address;
            this.station = station;
            this.mark = mark;
        }

        private Note joinedBy() {
            Note copy = new Note(address, station, false);
            copy.seen = seen;
            copy.seenAt = seenAt;
            return copy;
        }
    }

    private final Map<PlayerId, List<Note>> notes = new HashMap<>();
    private final Map<PlayerId, String> reports = new HashMap<>();
    /** Whom each player of the last household read followed. */
    private final Map<PlayerId, PlayerId> leaders = new HashMap<>();
    private LongSupplier ticker = Ticker.system();

    /** One load on its way: the note of the address sent last, which its outcome can take away. */
    public final class Writing {
        private final PlayerId coordinator;
        private final Favourite station;
        private final Map<PlayerId, Note> written = new HashMap<>();

        private Writing(PlayerId coordinator, Favourite station) {
            this.coordinator = coordinator;
            this.station = station;
        }

        /**
         * A further address of the same load is about to be sent, the station's own after the relay's; what was
         * noted before stays.
         *
         * @param address the address, or null if none is known
         */
        public void alsoSending(String address) {
            synchronized (LoadRecords.this) {
                written.clear();
                if (address == null) {
                    return;
                }
                for (PlayerId player : withFollowers(coordinator)) {
                    Note note = new Note(address, station, player.equals(coordinator));
                    List<Note> list = notes.computeIfAbsent(player, key -> new ArrayList<>());
                    list.add(note);
                    if (list.size() > KEPT) {
                        list.removeFirst();
                    }
                    written.put(player, note);
                }
            }
        }

        /** The load is out, or may still arrive: the note stays. */
        public void loaded() {
            synchronized (LoadRecords.this) {
                // Loading the address a player already reports brings no new report.
                written.forEach((player, note) -> {
                    if (RelayUris.sameMedia(note.address, reports.get(coordinator))) {
                        see(note);
                    }
                });
            }
        }

        /**
         * The address noted last was not loaded.
         *
         * @return whether there was a note of it to take away
         */
        public boolean nothingLoaded() {
            synchronized (LoadRecords.this) {
                written.forEach((player, note) -> notes.getOrDefault(player, new ArrayList<>()).remove(note));
                boolean taken = !written.isEmpty();
                written.clear();
                return taken;
            }
        }
    }

    /**
     * Sets the ticker the ten seconds are measured on.
     *
     * @param nanos a monotonic count of nanoseconds
     */
    public synchronized void clockedBy(LongSupplier nanos) {
        this.ticker = Objects.requireNonNull(nanos, "nanos");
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
     * Notes an address before it is sent.
     *
     * @param coordinator the player that is sent it; those that follow it are given it too
     * @param station the station, if it is played by its number; else null
     * @param address the address, or null if none is known, which notes nothing
     * @return the load on its way, to be told its outcome
     */
    public Writing writing(PlayerId coordinator, Favourite station, String address) {
        Writing writing = new Writing(Objects.requireNonNull(coordinator, "coordinator"), station);
        writing.alsoSending(address);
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
        Optional<Note> named = newest(player, address);
        if (named.isEmpty()) {
            notes.getOrDefault(player, new ArrayList<>()).removeIf(note -> note.seen);
            return;
        }
        see(named.get());
        // Those that follow it report only that they follow.
        for (PlayerId follower : withFollowers(player)) {
            newest(follower, address).ifPresent(this::see);
        }
    }

    /** Takes the household as it is grouped now. */
    synchronized void grouped(Topology topology) {
        topology.groups().stream().filter(group -> group.coordinator() != null)
            .forEach(group -> group.members().forEach(player -> {
                PlayerId leader = group.coordinator();
                PlayerId before = leaders.put(player, leader);
                if (!leader.equals(player) && !leader.equals(before)) {
                    List<Note> taken = new ArrayList<>();
                    notes.getOrDefault(leader, List.of()).forEach(note -> taken.add(note.joinedBy()));
                    notes.put(player, taken);
                }
            }));
    }

    /** Whether what the player reports is, by the newest note of it, a station it was loaded with by number. */
    synchronized boolean byNumber(PlayerId player, String address) {
        return newest(player, address).filter(note -> note.station != null && note.mark).isPresent();
    }

    /**
     * A station as a player is to be given it again.
     *
     * @param player the player that leads the group
     * @param station the station as it would be loaded
     * @return it under the title of the newest load of that number, else unchanged
     */
    public synchronized Favourite titled(PlayerId player, Favourite station) {
        return current(player).reversed().stream()
            .filter(note -> note.station != null && note.station.id().equals(station.id())).findFirst()
            .map(note -> GlobalPlayer.station(station.id(), note.station.title(), station.artUri()))
            .orElse(station);
    }

    private Optional<Note> newest(PlayerId player, String address) {
        return current(player).reversed().stream()
            .filter(note -> RelayUris.sameMedia(note.address, address)).findFirst();
    }

    /** The player's notes, oldest first, without those a reported one has outlived. */
    private List<Note> current(PlayerId player) {
        List<Note> list = notes.getOrDefault(player, new ArrayList<>());
        long now = ticker.getAsLong();
        for (int index = list.size() - 1; index > 0; index--) {
            Note note = list.get(index);
            if (note.seen && now - note.seenAt >= LATE_NANOS) {
                list.subList(0, index).clear();
                break;
            }
        }
        return list;
    }

    private void see(Note note) {
        if (!note.seen) {
            note.seen = true;
            note.seenAt = ticker.getAsLong();
        }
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

    @Override
    public synchronized String toString() {
        return "LoadRecords[players=" + notes.size() + "]";
    }
}
