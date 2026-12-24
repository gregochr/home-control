package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What plays and the relay supervisor share: the record of each coordinator, which starts with the favourite this
 * service played there (only those are ever moved to the relay), and the gate that shutdown closes before any more
 * relay addresses are sent (docs/STEP-11.md 3.1 to 3.5).
 */
public final class RelayPlays implements RelayHook {

    /** The longest a play waits for its station to deliver audio. */
    static final Duration AUDIO_WAIT = Duration.ofSeconds(2);
    /** How long after a play or reload the speaker must have connected. */
    static final Duration CONNECT_WITHIN = Duration.ofSeconds(5);

    private static final Logger LOG = LoggerFactory.getLogger(RelayPlays.class);

    private final RelayDirectory directory;
    private final CommandCounts counts;
    private final LongSupplier ticker;
    private final RelayRooms rooms;
    /** Read while a relay address is sent; written once, by shutdown, to wait for the sends under way. */
    private final ReentrantReadWriteLock gate = new ReentrantReadWriteLock();
    private volatile boolean closed;

    /**
     * Creates the notes.
     *
     * @param directory the stations
     * @param counts the accepted commands, for the stamp a fallback is guarded by
     * @param ticker the monotonic source
     */
    public RelayPlays(RelayDirectory directory, CommandCounts counts, LongSupplier ticker) {
        this.directory = directory;
        this.counts = counts;
        this.ticker = ticker;
        this.rooms = new RelayRooms(ticker);
    }

    @Override
    public Optional<Offer> offer(String favouriteId, PlayerId coordinator) {
        if (closed || !rooms.of(coordinator).mayMove()) {
            return Optional.empty();
        }
        Optional<RelayDirectory.Known> known = directory.offer(favouriteId);
        if (known.isEmpty()) {
            return Optional.empty();
        }
        long since = ticker.getAsLong();
        if (!known.get().station().awaitAudio(Deadline.after(ticker, AUDIO_WAIT))) {
            noAudioInTime(favouriteId, known.get());
            return Optional.empty();
        }
        return Optional.of(Offer.of(known.get(), since));
    }

    /**
     * The address may be out of date: the next direct play learns it again. A station that others are listening to is
     * kept and served meanwhile.
     */
    void noAudioInTime(String favouriteId, RelayDirectory.Known known) {
        if (known.station().listening()) {
            directory.stale(favouriteId, known.station());
        } else {
            directory.forget(favouriteId, known.station());
        }
    }

    @Override
    public void played(PlayerId coordinator, PlaySpec spec, FavouritePlay result, Offer offer) {
        RelayRoom room = rooms.of(coordinator);
        if (!(spec instanceof FavouriteSpec favourite)) {
            room.played(null);
            return;
        }
        room.played(new RelayRoom.Intent(favourite.favouriteId(), result.uri(), result.relayed(), false));
        if (result.missedRelay()) {
            miss();
        }
        if (result.relayed()) {
            RelayKey key = RelayKey.of(favourite.favouriteId(), result.relayedFrom().uri());
            room.give(key, offer.station());
            took(favourite.favouriteId(), favourite.alias(), result.relayedFrom());
            check(coordinator, key, offer.station(), offer.since(), counts.unchangedSincePlay(coordinator));
        }
    }

    /** A speaker could not be given, or did not reach, the relay. */
    void miss() {
        if (directory.missed()) {
            LOG.warn("No speaker can connect to the relay (is its port open in the firewall?): radio plays directly "
                + "for an hour");
        }
    }

    /** Notes a check that the coordinator connects to the station it was just given. */
    void check(PlayerId coordinator, RelayKey key, RelayStation station, long since,
               BooleanSupplier unchanged) {
        rooms.of(coordinator).check = new RelayRoom.Check(key, station, since,
            Deadline.after(ticker, CONNECT_WITHIN), unchanged, false, false);
    }

    /** A reload gave the coordinator a relay address of a station. */
    void movedToRelay(PlayerId coordinator, RelayKey key, RelayStation station) {
        RelayRoom room = rooms.of(coordinator);
        room.give(key, station);
        room.onRelay(true);
    }

    /** A speaker reported what it is loaded with. */
    void observed(PlayerId player, String uri) {
        rooms.of(player).observed(uri);
    }

    @Override
    public void took(String favouriteId, String alias, Favourite favourite) {
        directory.hold(RelayKey.of(favouriteId, favourite.uri()), new RelayDirectory.Held(alias, favourite));
    }

    /** Whether this run has sent this address of a favourite to any speaker. */
    boolean gave(RelayKey key) {
        return rooms.all().values().stream().anyMatch(room -> room.sentToRelay().contains(key));
    }

    RelayRooms rooms() {
        return rooms;
    }

    @Override
    public boolean closed() {
        return closed;
    }

    /**
     * Sends no more relay addresses, and waits for those being sent.
     *
     * @param patience the longest to wait
     * @throws InterruptedException if interrupted while waiting
     */
    void close(Duration patience) throws InterruptedException {
        closed = true;
        if (gate.writeLock().tryLock(patience.toNanos(), TimeUnit.NANOSECONDS)) {
            gate.writeLock().unlock();
        }
    }

    @Override
    public <T> T send(PlayerId coordinator, RelayKey key, Supplier<T> open, Supplier<T> otherwise) {
        // Noted before "closed" is read: either this sees the gate closed, or the hand-back sees the note.
        rooms.of(coordinator).sending(key);
        gate.readLock().lock();
        try {
            return closed ? otherwise.get() : open.get();
        } finally {
            gate.readLock().unlock();
        }
    }
}
