package org.gregochr.home.sonos.command;

import org.gregochr.home.platform.core.time.Ticker;
import java.util.stream.Stream;
import java.util.Set;
import java.net.InetAddress;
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
        this.rooms = new RelayRooms(ticker);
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
            check(coordinator, key, offer.station(), offer.since());
        }
    }

    /** A speaker could not be given, or did not reach, the relay. */
    void miss() {
        rooms.missed(directory.missed());
    }

    /** Notes a check that the coordinator connects to the station it was just given. */
    void check(PlayerId coordinator, RelayKey key, RelayStation station, long since) {
        RelayRoom room = rooms.of(coordinator);
        room.check = new RelayRoom.Check(key, station, since, room.speaker.loaded(),
            Deadline.after(ticker, CONNECT_WITHIN), counts.groupOf(coordinator), false, false);
    }

    @Override
    public Mark loading(PlayerId coordinator, String target) {
        Mark now = counts.mark();
        RelayRoom room = rooms.of(coordinator);
        room.speaker.loading(now);
        room.speaker.begin(target, room.media);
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
        rooms.of(coordinator).speaker.loading(counts.mark());
    }

    @Override
    public void found(PlayerId coordinator, TransportState state, String uri) {
        Mark at = counts.mark();
        noted(coordinator, state, rooms.of(coordinator).speaker.found(state, at, uri), at);
    }

    /**
     * Writes into the record of intents what a speaker was seen to do. Only a coordinator's stop or start is anyone's
     * doing: a member's is the grouping's.
     */
    void noted(PlayerId player, TransportState now, SpeakerHistory.Change change, Mark at) {
        if (change == SpeakerHistory.Change.STALE || !counts.leads(player)) {
            return;
        }
        if (change == SpeakerHistory.Change.DOUBTED && neverGotIt(player, at)) {
            // Ours either way, so there is nothing to read the speaker for.
            rooms.of(player).speaker.judged(at);
        } else if (change == SpeakerHistory.Change.STOPPED) {
            if (!neverGotIt(player, at)) {
                counts.appStopped(player, at);
            }
        } else if (change == SpeakerHistory.Change.STARTED) {
            rooms.of(player).speaker.follows().ifPresent(quiet -> counts.appStarted(player, quiet, at));
        }
        if (now == TransportState.PLAYING) {
            counts.seenPlaying(player);
        }
    }

    /**
     * Whether a move's connection check is open and no speaker has connected to its station since: a stop is then our
     * failed move, not anyone's doing. A connection that may be another room's counts as this room's, to be quiet.
     */
    private boolean neverGotIt(PlayerId coordinator, Mark stop) {
        RelayRoom room = rooms.of(coordinator);
        RelayRoom.Check check = room.check;
        if (check == null || check.pressed() || room.heardSince(check)
                || stop.at() - check.load().at() > Ticker.nanos(CONNECT_WITHIN)) {
            return false;
        }
        Set<InetAddress> speakers = counts.speakers();
        return Stream.concat(Stream.of(check.station()), directory.served(check.key()).stream())
            .noneMatch(station -> speakers.stream()
                .anyMatch(speaker -> station.connectedSince(speaker, check.since())));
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
