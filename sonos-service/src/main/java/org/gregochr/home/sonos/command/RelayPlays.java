package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.StationIds;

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

    private final RelayDirectory directory;
    private final CommandCounts counts;
    private final LongSupplier ticker;
    private final RelayRooms rooms;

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
        this.rooms = new RelayRooms(ticker, counts, directory);
    }

    @Override
    public Optional<Offer> offer(String favouriteId, PlayerId coordinator) {
        RelayRoom room = rooms.of(coordinator);
        if (rooms.gate.closed() || !room.mayMove()) {
            return Optional.empty();
        }
        Optional<RelayDirectory.Known> known = directory.offer(favouriteId, room::offer);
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

    /** The station gave a play or a move no audio in time. */
    void noAudioInTime(String favouriteId, RelayDirectory.Known known) {
        directory.noAudioInTime(StationIds.of(favouriteId, known.favouriteUri()), known.station());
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
            room.leftOff(offer.station());
            miss();
        }
        if (result.relayed()) {
            RelayKey key = RelayKey.of(favourite.favouriteId(), result.relayedFrom().uri());
            room.give(key, offer.station());
            took(favourite.favouriteId(), favourite.alias(), result.relayedFrom());
            checked(coordinator);
        }
    }

    /** A speaker could not be given, or did not reach, the relay. */
    void miss() {
        rooms.missed(directory.missed());
    }

    /**
     * A relay address is about to be sent: a check that the coordinator connects to it, open from the moment it goes
     * out, so that nothing said in between is taken for a person's.
     */
    @Override
    public void checking(PlayerId coordinator, RelayKey key, RelayStation station, long since) {
        rooms.of(coordinator).coming = new RelayRoom.Check(key, station, since, new Mark(0, 0), null,
            counts.groupOf(coordinator), false, false);
    }

    /** The load has ended with the speaker on the relay: the time it has to connect in runs from now. */
    @Override
    public void checked(PlayerId coordinator) {
        RelayRoom room = rooms.of(coordinator);
        var check = room.check;
        if (check != null && check.due() == null) {
            room.swapCheck(check, check.due(Deadline.after(ticker, CONNECT_WITHIN)));
        }
    }

    /** The load has ended without the speaker on the relay: there is nothing to check. */
    @Override
    public void unchecked(PlayerId coordinator) {
        RelayRoom room = rooms.of(coordinator);
        room.coming = null;
        var check = room.check;
        if (check != null && check.due() == null) {
            room.swapCheck(check, null);
        }
    }

    /** Opens the check that waits for this stamp's load, if one does. */
    private static void open(RelayRoom room, Mark stamp) {
        var coming = room.coming;
        if (coming != null) {
            room.coming = null;
            room.check = coming.sent(stamp);
        }
    }

    @Override
    public Mark loading(PlayerId coordinator, String target) {
        Mark now = counts.mark();
        RelayRoom room = rooms.of(coordinator);
        room.speaker.loading(now);
        room.speaker.begin(target, room.media);
        open(room, now);
        return now;
    }

    @Override
    public void begin(PlayerId coordinator, String target) {
        rooms.of(coordinator).speaker.begin(target, rooms.of(coordinator).media);
    }

    @Override
    public void ended(PlayerId coordinator, boolean took) {
        ended(coordinator, took, true);
    }

    @Override
    public void ended(PlayerId coordinator, boolean took, boolean played) {
        rooms.of(coordinator).speaker.end(took, played);
    }

    @Override
    public void unstamp(PlayerId coordinator) {
        rooms.of(coordinator).speaker.unload();
    }

    @Override
    public void stamp(PlayerId coordinator) {
        RelayRoom room = rooms.of(coordinator);
        Mark now = counts.mark();
        room.speaker.loading(now);
        open(room, now);
    }

    @Override
    public void found(PlayerId coordinator, TransportState state, String uri) {
        var at = counts.mark();
        rooms.notes.heard(coordinator, state, rooms.of(coordinator).speaker.found(state, at, uri), at);
    }

    @Override
    public boolean silent(PlayerId coordinator) {
        return counts.silent(coordinator);
    }

    @Override
    public boolean seenSince(PlayerId coordinator, Mark since) {
        return rooms.of(coordinator).speaker.seenSince(since);
    }

    /** What the relay owes its rooms. */
    RelayDebts debts() {
        return new RelayDebts(rooms, counts, ticker);
    }

    /** The next moment in the one order. */
    Mark mark() {
        return counts.mark();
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

    RelayRooms rooms() {
        return rooms;
    }

    @Override
    public boolean closed() {
        return rooms.gate.closed();
    }

    /**
     * Sends no more relay addresses, and waits for those being sent.
     *
     * @param patience the longest to wait
     * @throws InterruptedException if interrupted while waiting
     */
    void close(Duration patience) throws InterruptedException {
        rooms.gate.close(patience);
    }

    @Override
    public <T> T send(PlayerId coordinator, RelayKey key, Supplier<T> open, Supplier<T> otherwise) {
        // Noted before "closed" is read: either this sees the gate closed, or the hand-back sees the note.
        rooms.of(coordinator).sending(key);
        return rooms.gate.send(open, otherwise);
    }
}
